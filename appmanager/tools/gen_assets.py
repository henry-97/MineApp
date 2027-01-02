#!/usr/bin/env python3
# -*- coding: utf-8 -*-
"""从 webui/frontend.py 生成 APK 需要的资源。

产出：
  assets/index.html            —— 注入 fetch→Java shim 并做语法安全的 CSS/HTML/JS 注释与空白压缩
  src/java/.../AppNames.java   —— 包名到中文名的映射
  src/java/.../BuildCfg.java   —— AUTO_LANG 与编译期 IS_MULTI 常量（供 R8 树摇精简经典版）
"""
import argparse
import os
import re
import shutil
import subprocess
import sys
import tempfile

BASE = os.path.dirname(os.path.dirname(os.path.abspath(__file__)))
SRC = os.path.join(os.path.dirname(BASE), "termux", "webui", "frontend.py")
PKG_DIR = os.path.join(BASE, "src", "java", "com", "henry", "appmanager")

SHIM = r"""
<script>
/* 本地桥接：把 fetch 重定向到 Java 层，前端逻辑无需任何改动 */
(function(){
  var seq = 0, pending = {};
  window.__bridgeResult = function(id, json){
    var cb = pending[id];
    if (!cb) return;
    delete pending[id];
    clearTimeout(cb.timer);
    try { cb.resolve(JSON.parse(json)); } catch (e) { cb.reject(new Error("invalid reply")); }
  };
  window.__nameProgress=function(id,json){
    var job=pending[id];
    if(!job||!job.onNames)return;
    try {job.onNames(JSON.parse(json));} catch(e){}
  };
  function call(method, arg, onNames){
    return new Promise(function(resolve,reject){
      var id = ++seq;
      var timeout = /^(optimize|restrict|unrestrict|freeze|unfreeze|backuprestore)$/.test(method) ? 600000 : 120000;
      var task = pending[id] = {resolve:resolve,reject:reject};
      if(method==='listnames')task.onNames=onNames;
      if (method==='perf'||(method==='tune'&&/^(powerState$|(perf|save|balanced)=)/.test(arg))) timeout=30000;
      if (/^(listicon|wirelessPair|chanstate|setchan|perf|tune|opensetting|optimize|bootsetup|recoveradb|bootcheck|bootcopy|liststats|listnames|requestapproval|list|setop|appops|policycheck|policyclear|restrict|unrestrict|freeze|unfreeze|backuprestore)$/.test(method))
        task.timer = setTimeout(function(){
        delete pending[id]; reject(new Error(method+" timeout"));
      }, timeout);
      try { Bridge[method](id, arg); }
      catch (e) { clearTimeout(task.timer); delete pending[id]; reject(e); }
    });
  }
  window.__listIcon=function(pkg){return call('listicon',pkg);};
  var NOARG = {wirelessPair:1,requestapproval:1,bootcopy:1,usage:1,aotsync:1,aotstate:1,chanstate:1,recoveradb:1,rebootdev:1,
    shizukustate:1,shizukuask:1,a11ystate:1,a11ygrant:1,appinfo:1,a11ysettings:1,wifisettings:1,
    refreshstat:1,riskok:1,riskagree:1,historyclear:1,history:1,relaylist:1,pickapk:1,update:1,
    notice:1,keepalive:1,installprogress:1,safetystatus:1,exstatus:1,powernow:1,powerstats:1,
    appopssummary:1,backupstate:1,backuppick:1};
  var PKGS = {freeze:1,unfreeze:1,shortcut:1,restrict:1,unrestrict:1};
  var BOOL_ON = {perf:1,aotkeep:1,a11ykeep:1,hiderecents:1};
  var RAW_JSON = {optimize:1,safetyfeedback:1,backupsave:1,backupshare:1,backuprestore:1};
  window.fetch = function(url, opts){
    var body = {};
    if (opts && opts.body) { try { body = JSON.parse(opts.body); } catch (e) {} }
    var pkgs = JSON.stringify(body.pkgs || []);
    var path = String(url || '').split('?')[0];
    var ep = path.indexOf('/api/') === 0 ? path.slice(5) : '';
    var p;
    if(ep==='list') p=call(ep,'base');
    else if(ep==='liststats'||ep==='listnames') p=call(ep,String(body.snapshot||''),opts&&opts.onNames);
    else if(ep==='bootsetup') p=call(ep,(body.action||'')+'|'+(body.lang==='en'?'en':'zh'));
    else if(ep==='bootcheck') p=call(ep,body.action||'state');
    else if (NOARG[ep]) p = call(ep, '');
    else if (ep==='freeze' && Array.isArray(body.confirmed) && body.confirmed.length)
      p=call(ep,JSON.stringify({pkgs:body.pkgs,confirmed:body.confirmed}));
    else if (ep==='unrestrict' && Array.isArray(body.defaults) && body.defaults.length)
      p=call(ep,JSON.stringify({pkgs:body.pkgs,defaults:body.defaults}));
    else if (ep==='policysettings') p=call(ep,String(body.pkg||''));
    else if (PKGS[ep]) p = call(ep, pkgs);
    else if (BOOL_ON[ep]) p = call(ep, body.on ? '1' : '0');
    else if (RAW_JSON[ep]) p = call(ep, JSON.stringify(body || {}));
    else if (ep === 'battsettings') p = call('battSettings', '');
    else if (ep === 'shortcutkeep') p = call(ep, body.sec == null ? '' : String(body.sec));
    else if (ep === 'tune') p = call(ep, body.k || '');
    else if (ep === 'millet') p = call(ep, typeof body.csv==='string'?JSON.stringify(body):'');
    else if (ep === 'name') p = call(ep, body.name || '');
    else if (ep === 'icon') p = call(ep, body.key || '');
    else if (ep === 'kill') p = call(ep, (body.pkg || '') + '|' + (body.pss || 0));
    else if (ep === 'locate') p = call(ep,
        (body.label || '') + '|' + (body.hint || '') + '|' +
        (body.page == null ? -1 : body.page) + '|' +
        (body.found || '') + '|' + (body.nf || '') + '|' + (body.pkg || ''));
    else if (ep === 'buildindex') p = call(ep, body.classic ? 'classic' : '');
    else if (ep === 'jslog') p = call(ep, String(body.msg || ''));
    else if (ep === 'aot') p = call(ep, (body.pkg || '') + '|' + (body.on ? '1' : '0'));
    else if (ep === 'setport') p = call(ep, String(body.port == null ? '' : body.port));
    else if (ep === 'setchan') p = call(ep, body.chan || '');
    else if (ep === 'setnight') p = call(ep, body.dark ? '1' : '0');
    else if (ep === 'procs') p = call(ep, String(body.pkg || ''));
    else if (ep === 'historylimit') p = call(ep, String(body.limit === undefined ? '' : body.limit));
    else if (ep === 'relayset') p = call(ep, String((body.pkg || '') + '|' + (body.on ? '1' : '0')));
    else if (ep === 'batterycal') p = call(ep, String(body.modes || ''));
    else if (ep === 'design') p = call(ep, String(body.mah || 0));
    else if (ep === 'opensetting') p = call(ep, String(body.k || ''));
    else if (ep === 'installupdate') p = call(ep, String(body.url || '') + '|' + String(body.sha256 || '') + '|' + String(body.site_url || '') + '|' + String(body.site_sha256 || ''));
    else if (ep === 'safetyinfo') p = call(ep, (body.pkg || '') + '|' + (body.lang || 'zh') + '|' + (body.ex ? '1' : '0'));
    else if (ep === 'safetyexinfo') p = call(ep, (body.pkg || '') + '|' + (body.lang || 'zh'));
    else if (ep === 'safetycheck') p = call(ep, pkgs);
    else if (ep === 'safetysync') p = call(ep, body.clear ? 'clear' : '');
    else if (ep === 'safetybrowse') p = call(ep, (body.lang || 'zh') + '|' + (body.level || '') + '|' + (body.offset || 0) + '|' + (body.limit || 60) + '|' + (body.q || ''));
    else if (ep === 'appops' || ep === 'policycheck' || ep === 'policyclear') p = call(ep, String(body.pkg || ''));
    else if (ep === 'setop') p = call(ep, (body.pkg || '') + '|' + (body.op || '') + '|' + (body.foreground ? '2' : body.allow ? '1' : '0'));
    else if (ep === 'sharelog') p = call(ep, body.lang || 'zh');
    else if (ep === 'shareapk') p = call(ep, String(body.pkg || '') + '|' + String(body.lang || 'zh'));
    else if (ep === 'backupdir') p = call(ep, String(body.action || ''));
    else p = Promise.resolve({});
    return p.then(function(d){
      return { ok: true, json: function(){ return Promise.resolve(d); } };
    });
  };
})();
</script>
"""

_REGEX_PREV_KEYWORDS = {
    "return", "case", "throw", "in", "instanceof", "typeof", "void", "delete", "do", "else", "new", "yield"
}
_REGEX_PREV_CHARS = set("(,=:;[!&|?{};\n+-*%^~<>")


def _strip_js_comments(js: str) -> str:
    """词法级去除 JS 的 // 与 /* */ 注释，完整保护单双引号字符串、模板字符串与正则字面量。"""
    out = []
    n = len(js)
    i = 0
    prev_tok_ch = "\n"
    prev_word = ""

    while i < n:
        ch = js[i]
        nxt = js[i + 1] if i + 1 < n else ""

        # 单引号 / 双引号字符串
        if ch in ("'", '"'):
            quote = ch
            out.append(ch)
            i += 1
            while i < n:
                c = js[i]
                out.append(c)
                if c == "\\" and i + 1 < n:
                    out.append(js[i + 1])
                    i += 2
                    continue
                i += 1
                if c == quote:
                    break
            prev_tok_ch = quote
            prev_word = ""
            continue

        # 模板字符串（保守原样透传）
        if ch == "`":
            out.append(ch)
            i += 1
            while i < n:
                c = js[i]
                out.append(c)
                if c == "\\" and i + 1 < n:
                    out.append(js[i + 1])
                    i += 2
                    continue
                i += 1
                if c == "`":
                    break
            prev_tok_ch = "`"
            prev_word = ""
            continue

        # 单行注释 //
        if ch == "/" and nxt == "/":
            i += 2
            while i < n and js[i] != "\n":
                i += 1
            continue

        # 块注释 /* ... */
        if ch == "/" and nxt == "*":
            i += 2
            has_nl = False
            while i < n:
                if js[i] == "\n":
                    has_nl = True
                if js[i] == "*" and i + 1 < n and js[i + 1] == "/":
                    i += 2
                    break
                i += 1
            # 保留换行或空格，防止把相邻标识符粘在一起
            out.append("\n" if has_nl else " ")
            continue

        # 正则字面量 /.../flags
        if ch == "/" and (prev_tok_ch in _REGEX_PREV_CHARS or prev_word in _REGEX_PREV_KEYWORDS):
            out.append(ch)
            i += 1
            in_cls = False
            while i < n:
                c = js[i]
                out.append(c)
                if c == "\\" and i + 1 < n:
                    out.append(js[i + 1])
                    i += 2
                    continue
                if c == "[":
                    in_cls = True
                elif c == "]":
                    in_cls = False
                elif c == "/" and not in_cls:
                    i += 1
                    while i < n and js[i].isalpha():
                        out.append(js[i])
                        i += 1
                    break
                elif c == "\n":
                    i += 1
                    break
                i += 1
            prev_tok_ch = ")"
            prev_word = ""
            continue

        out.append(ch)
        if ch.isalnum() or ch in ("_", "$"):
            prev_word += ch
            prev_tok_ch = "A"
        elif ch in (" ", "\t", "\r"):
            pass
        elif ch == "\n":
            prev_tok_ch = "\n"
            prev_word = ""
        else:
            prev_tok_ch = ch
            prev_word = ""
        i += 1

    lines = []
    for line in "".join(out).split("\n"):
        s = line.strip()
        if s:
            lines.append(s)
    return "\n".join(lines)


def _minify_css(css: str) -> str:
    """去除 CSS 注释与冗余空白，保留 calc() 内 + / - 两侧空格。"""
    css = re.sub(r"/\*.*?\*/", "", css, flags=re.S)
    css = re.sub(r"\s+", " ", css)
    css = re.sub(r"\s*([{}:;,>~])\s*", r"\1", css)
    css = css.replace(";}", "}")
    return css.strip()


def _find_esbuild() -> str:
    """自动发现本机 esbuild（环境变量 / PATH / 全局 npm wrangler 内置），找不到则无痛回退纯 Python 压缩。"""
    cand = [os.environ.get("ESBUILD", ""), shutil.which("esbuild") or ""]
    appdata = os.environ.get("APPDATA", "")
    if appdata:
        cand.extend([
            os.path.join(appdata, "npm", "node_modules", "wrangler", "node_modules", "@esbuild", "win32-x64", "esbuild.exe"),
            os.path.join(appdata, "npm", "node_modules", "@esbuild", "win32-x64", "esbuild.exe"),
            os.path.join(appdata, "npm", "node_modules", "esbuild", "bin", "esbuild"),
        ])
    for p in cand:
        if p and os.path.isfile(p):
            return p
    return ""


def _esbuild_minify(esb: str, code: str, loader: str, iife: bool = False) -> str:
    src = ("(function(){\n" + code + "\n})();") if iife else code
    # 锁定 chrome51（Android 7.0 API 24 出厂系统 WebView 基线）：
    # 阻止 esbuild 将 top/right/bottom/left 折叠为 inset:0（Chrome 87+）或将 rgba() 转为 #RRGGBBAA（Chrome 62+）。
    cmd = [esb, f"--loader={loader}", "--minify", "--target=chrome51", "--charset=utf8"]
    r = subprocess.run(cmd, input=src.encode("utf-8"), capture_output=True)
    if r.returncode != 0:
        raise RuntimeError(f"esbuild ({loader}) failed:\n" + r.stderr.decode("utf-8", "replace"))
    return r.stdout.decode("utf-8").strip()


def minify(html: str) -> str:
    """语法安全的 HTML/CSS/JS 压缩：优先用 esbuild 深度压缩混淆（零运行功耗开销、解析更快），缺失时回退纯 Python。"""
    esb = _find_esbuild()
    tokens = re.split(r"(<script[^>]*>.*?</script>|<style[^>]*>.*?</style>)", html, flags=re.S)
    parts = []
    for tok in tokens:
        if not tok:
            continue
        if tok.startswith("<style"):
            m = re.match(r"(<style[^>]*>)(.*?)(</style>)", tok, flags=re.S)
            if m:
                css = _esbuild_minify(esb, m.group(2), "css") if esb else _minify_css(m.group(2))
                parts.append(m.group(1) + css + m.group(3))
            else:
                parts.append(tok)
        elif tok.startswith("<script"):
            m = re.match(r"(<script[^>]*>)(.*?)(</script>)", tok, flags=re.S)
            if m:
                body = m.group(2)
                if esb:
                    # 仅对主脚本包一层 IIFE 供局部变量/函数名混淆（SHIM 自身已是 IIFE）；
                    # 所有 Java→JS 入口均已挂在 window.*（__bridgeResult/__onMem/__onPower/__onAdbRecovered/__idxDone/load）
                    need_iife = "window.__bridgeResult" not in body
                    js = _esbuild_minify(esb, body, "js", iife=need_iife)
                    parts.append(m.group(1) + js + m.group(3))
                else:
                    parts.append(m.group(1) + "\n" + _strip_js_comments(body) + "\n" + m.group(3))
            else:
                parts.append(tok)
        else:
            cleaned = re.sub(r"<!--.*?-->", "", tok, flags=re.S)
            lines = [l.strip() for l in cleaned.split("\n") if l.strip()]
            if lines:
                frag = "".join(lines)
                frag = re.sub(r">\s+<", "><", frag)
                parts.append(frag)
    return "".join(parts)


def verify_js_syntax(html: str) -> None:
    node = shutil.which("node")
    if not node:
        return
    tmp_path = os.path.join(tempfile.gettempdir(), "mineapp_js_syntax_check.js")
    scripts = re.findall(r"<script[^>]*>(.*?)</script>", html, flags=re.S)
    for idx, code in enumerate(scripts):
        with open(tmp_path, "w", encoding="utf-8", newline="\n") as tf:
            tf.write(code)
        r = subprocess.run([node, "--check", tmp_path], capture_output=True, text=True)
        if r.returncode != 0:
            raise RuntimeError("JS syntax check failed on script #%d:\n%s" % (idx, r.stderr))


def main() -> int:
    ap = argparse.ArgumentParser()
    ap.add_argument("edition", nargs="?", default="main")
    ap.add_argument("--assets-out", default=os.path.join(BASE, "assets"))
    ap.add_argument("--gen-out", default=os.path.join(BASE, "build", "gen"))
    args = ap.parse_args()

    src = open(SRC, encoding="utf-8").read()

    m = re.search(r"HTML = r'''(.*?)'''\n", src, re.S)
    if not m:
        print("未找到 HTML 块")
        return 1
    html = m.group(1)

    idx = html.find("<body>")
    if idx < 0:
        print("未找到 <body>")
        return 1
    idx += len("<body>")
    html = html[:idx] + SHIM + html[idx:]

    html = html.replace("env(safe-area-inset-top)", "var(--sat, env(safe-area-inset-top))")
    html = html.replace("env(safe-area-inset-bottom)", "var(--sab, env(safe-area-inset-bottom))")

    man = open(os.path.join(BASE, "src", "AndroidManifest.xml"), encoding="utf-8").read()
    mv = re.search(r'android:versionName="([^"]+)"', man)
    ver = mv.group(1) if mv else "?"
    html = html.replace("__APP_VERSION__", ver)
    mc = re.search(r'android:versionCode="(\d+)"', man)
    version_code = mc.group(1) if mc else "0"
    html = html.replace("__VERSION_CODE__", version_code)

    os.makedirs(args.assets_out, exist_ok=True)
    raw = len(html.encode("utf-8"))
    html = minify(html)
    verify_js_syntax(html)
    out_len = len(html.encode("utf-8"))
    print("index.html  %d -> %d 字节（省 %d，node --check 通过）" % (raw, out_len, raw - out_len))
    with open(os.path.join(args.assets_out, "index.html"), "w", encoding="utf-8", newline="\n") as f:
        f.write(html)

    # ---- 包名映射 ----
    m = re.search(r"APP_NAMES = \{(.*?)\n\}", src, re.S)
    if not m:
        print("未找到 APP_NAMES")
        return 1
    pairs = re.findall(r'"([^"]+)"\s*:\s*"([^"]+)"', m.group(1))

    packed = "\\n".join("%s=%s" % (k, v) for k, v in pairs)
    lines = [
        "package com.henry.appmanager;",
        "",
        "import java.util.HashMap;",
        "import java.util.Map;",
        "",
        "/** 由 tools/gen_assets.py 从 frontend.py 的 APP_NAMES 自动生成，请勿手改。 */",
        "public final class AppNames {",
        "    public static final Map<String, String> MAP = new HashMap<String, String>();",
        "    static {",
        '        for (String s : "%s".split("\\n")) {' % packed,
        "            int i = s.indexOf('=');",
        "            if (i > 0) MAP.put(s.substring(0, i), s.substring(i + 1));",
        "        }",
        "    }",
        "",
        "    private AppNames() { }",
        "}",
        "",
    ]

    os.makedirs(PKG_DIR, exist_ok=True)
    with open(os.path.join(PKG_DIR, "AppNames.java"), "w", encoding="utf-8", newline="\n") as f:
        f.write("\n".join(lines))

    # ---- 编译期常量：AUTO_LANG + IS_MULTI（供 R8 对经典版常量折叠与树摇） ----
    ma = re.search(r"var AUTO_LANG = '(\w+)';", src)
    auto_lang = ma.group(1) if ma else "en"
    is_multi = args.edition.lower() == "multi"
    ex_base = os.environ.get(
        "MINEAPP_EX_BASE_URL", "https://feedback.mineapp.download"
    ).rstrip("/").replace("\\", "\\\\").replace('"', '\\"')
    safety_base = os.environ.get(
        "MINEAPP_PKG_SAFETY_BASE_URL", "https://www.mineapp.download/rules/"
    ).rstrip("/").replace("\\", "\\\\").replace('"', '\\"') + "/"
    cfg = [
        "package com.henry.appmanager;",
        "",
        "/** 由 tools/gen_assets.py 自动生成，请勿手改。 */",
        "public final class BuildCfg {",
        "    /** 「自动」档固定用的名称语言：en = 英文名，zh = 中文名。发布时改 frontend.py */",
        "    public static final String AUTO_LANG = \"%s\";" % auto_lang,
        "",
        "    /** 编译期版本标记：false = 经典版（R8 树摇剔除多通道专有分支），true = 多通道版 */",
        "    public static final boolean IS_MULTI = %s;" % ("true" if is_multi else "false"),
        "",
        "    /** 当前构建版本；公开识别库会用它做最低版本校验。 */",
        "    public static final String APP_VERSION = \"%s\";" % ver,
        "    public static final int APP_VERSION_CODE = %s;" % version_code,
        "",
        "    /** Exclusive-feedback base URL; default is production. */",
        "    public static final String EX_BASE_URL = \"%s\";" % ex_base,
        "",
        "    /** Public package-safety dictionary base URL; default is production. */",
        "    public static final String PKG_SAFETY_BASE_URL = \"%s\";" % safety_base,
        "",
        "    private BuildCfg() { }",
        "}",
        "",
    ]
    with open(os.path.join(PKG_DIR, "BuildCfg.java"), "w", encoding="utf-8", newline="\n") as f:
        f.write("\n".join(cfg))

    print("index.html   %d 字节" % out_len)
    print("AppNames.java %d 条映射" % len(pairs))
    print("BuildCfg.java AUTO_LANG=%s IS_MULTI=%s" % (auto_lang, is_multi))
    return 0


if __name__ == "__main__":
    sys.exit(main())
