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
    var data = {};
    try { data = JSON.parse(json); } catch (e) { data = {}; }
    cb(data);
  };
  function call(method, arg){
    return new Promise(function(resolve){
      var id = ++seq;
      pending[id] = resolve;
      try { Bridge[method](id, arg); }
      catch (e) { delete pending[id]; resolve({ok:false, bridgeError:method}); }
    });
  }
  window.fetch = function(url, opts){
    var body = {};
    if (opts && opts.body) { try { body = JSON.parse(opts.body); } catch (e) {} }
    var pkgs = JSON.stringify(body.pkgs || []);
    var path = String(url || '').split('?')[0];
    var p;
    if (path === '/api/list') p = call('list', '');
    else if (path === '/api/freeze') p = call('freeze', pkgs);
    else if (path === '/api/unfreeze') p = call('unfreeze', pkgs);
    else if (path === '/api/shortcut') p = call('shortcut', pkgs);
    else if (path === '/api/shortcutkeep') p = call('shortcutkeep', body.sec == null ? '' : String(body.sec));
    else if (path === '/api/restrict') p = call('restrict', pkgs);
    else if (path === '/api/unrestrict') p = call('unrestrict', pkgs);
    else if (path === '/api/perf') p = call('perf', body.on ? '1' : '0');
    else if (path === '/api/usage') p = call('usage', '');
    else if (path === '/api/tune') p = call('tune', body.k || '');
    else if (path === '/api/millet') p = call('millet', body.csv || '');
    else if (path === '/api/name') p = call('name', body.name || '');
    else if (path === '/api/icon') p = call('icon', body.key || '');
    else if (path === '/api/kill') p = call('kill', (body.pkg || '') + '|' + (body.pss || 0));
    else if (path === '/api/locate') p = call('locate',
        (body.label || '') + '|' + (body.hint || '') + '|' +
        (body.page == null ? -1 : body.page) + '|' +
        (body.found || '') + '|' + (body.nf || '') + '|' + (body.pkg || ''));
    else if (path === '/api/buildindex') p = call('buildindex', body.classic ? 'classic' : '');
    else if (path === '/api/aotsync') p = call('aotsync', '');
    else if (path === '/api/aotkeep') p = call('aotkeep', body.on ? '1' : '0');
    else if (path === '/api/aotstate') p = call('aotstate', '');
    else if (path === '/api/aot') p = call('aot', (body.pkg || '') + '|' + (body.on ? '1' : '0'));
    else if (path === '/api/setport') p = call('setport', String(body.port == null ? '' : body.port));
    else if (path === '/api/chanstate') p = call('chanstate', '');
    else if (path === '/api/setchan') p = call('setchan', body.chan || '');
    else if (path === '/api/bootrecoverstate') p = call('bootrecoverstate', '');
    else if (path === '/api/bootrecover') p = call('bootrecover', body.on ? '1' : '0');
    else if (path === '/api/recoveradb') p = call('recoveradb', '');
    else if (path === '/api/rebootdev') p = call('rebootdev', '');
    else if (path === '/api/shizukustate') p = call('shizukustate', '');
    else if (path === '/api/shizukuask') p = call('shizukuask', '');
    else if (path === '/api/a11ykeep') p = call('a11ykeep', body.on ? '1' : '0');
    else if (path === '/api/a11ystate') p = call('a11ystate', '');
    else if (path === '/api/a11ygrant') p = call('a11ygrant', '');
    else if (path === '/api/appinfo') p = call('appinfo', '');
    else if (path === '/api/a11ysettings') p = call('a11ysettings', '');
    else if (path === '/api/wifisettings') p = call('wifisettings', '');
    else if (path === '/api/setnight') p = call('setnight', body.dark ? '1' : '0');
    else if (path === '/api/refreshstat') p = call('refreshstat', '');
    else if (path === '/api/riskok') p = call('riskok', '');
    else if (path === '/api/procs') p = call('procs', String(body.pkg || ''));
    else if (path === '/api/riskagree') p = call('riskagree', '');
    else if (path === '/api/historylimit') p = call('historylimit', String(body.limit === undefined ? '' : body.limit));
    else if (path === '/api/historyclear') p = call('historyclear', '');
    else if (path === '/api/history') p = call('history', '');
    else if (path === '/api/relaylist') p = call('relaylist', '');
    else if (path === '/api/relayset') p = call('relayset', String((body.pkg || '') + '|' + (body.on ? '1' : '0')));
    else if (path === '/api/update') p = call('update', '');
    else if (path === '/api/notice') p = call('notice', '');
    else if (path === '/api/design') p = call('design', String(body.mah || 0));
    else if (path === '/api/opensetting') p = call('opensetting', String(body.k || ''));
    else if (path === '/api/battsettings') p = call('battSettings', '');
    else if (path === '/api/keepalive') p = call('keepalive', '');
    else if (path === '/api/installupdate') p = call('installupdate', String(body.url || '') + (body.sha256 ? '|' + String(body.sha256) : ''));
    else if (path === '/api/installprogress') p = call('installprogress', '');
    else if (path === '/api/hiderecents') p = call('hiderecents', body.on ? '1' : '0');
    else if (path === '/api/safetystatus') p = call('safetystatus', '');
    else if (path === '/api/safetyinfo') p = call('safetyinfo', (body.pkg || '') + '|' + (body.lang || 'zh') + '|' + (body.ex ? '1' : '0'));
    else if (path === '/api/safetycheck') p = call('safetycheck', (body.lang || 'zh') + '|' + pkgs);
    else if (path === '/api/safetysync') p = call('safetysync', body.clear ? 'clear' : '');
    else if (path === '/api/safetybrowse') p = call('safetybrowse', (body.lang || 'zh') + '|' + (body.level || '') + '|' + (body.offset || 0) + '|' + (body.limit || 60) + '|' + (body.q || ''));
    else if (path === '/api/safetyfeedback') p = call('safetyfeedback', JSON.stringify(body || {}));
    else if (path === '/api/powernow') p = call('powernow', '');
    else if (path === '/api/powerstats') p = call('powerstats', '');
    else if (path === '/api/appops') p = call('appops', String(body.pkg || ''));
    else if (path === '/api/setop') p = call('setop', (body.pkg || '') + '|' + (body.op || '') + '|' + (body.allow ? '1' : '0'));
    else if (path === '/api/appopssummary') p = call('appopssummary', '');
    else if (path === '/api/sharelog') p = call('sharelog', body.lang || 'zh');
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
    cmd = [esb, f"--loader={loader}", "--minify", "--target=es2017", "--charset=utf8"]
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


def _write_ex_key_java(gen_out: str) -> str:
    """将本地独家规则主密钥以构建期随机 XOR 掩码写入 gitignored 的 build/gen/.../ExKey.java。
    开源仓库不含任何密钥；外部开发者未配置 EX_KEY_FILE 时自动生成空桩，零报错编译。
    """
    out_dir = os.path.join(gen_out, "com", "henry", "appmanager")
    os.makedirs(out_dir, exist_ok=True)
    key_file = os.environ.get("EX_KEY_FILE", "").strip()
    key_bytes = None
    if key_file and os.path.isfile(key_file):
        raw = open(key_file, encoding="utf-8").read().strip()
        if len(raw) == 64:
            try:
                key_bytes = bytes.fromhex(raw)
            except ValueError:
                key_bytes = None
    if key_bytes and len(key_bytes) == 32:
        mask = os.urandom(32)
        xored = bytes(a ^ b for a, b in zip(key_bytes, mask))
        def fmt(bs):
            return ", ".join(str(b - 256 if b > 127 else b) for b in bs)
        lines = [
            "package com.henry.appmanager;",
            "",
            "/** 构建期注入（位于 build/gen/，不进仓库）。 */",
            "final class ExKey {",
            "    private static final byte[] A = { %s };" % fmt(xored),
            "    private static final byte[] B = { %s };" % fmt(mask),
            "    static boolean enabled() { return true; }",
            "    static byte[] get() {",
            "        byte[] out = new byte[A.length];",
            "        for (int i = 0; i < A.length; i++) out[i] = (byte) (A[i] ^ B[i]);",
            "        return out;",
            "    }",
            "    private ExKey() { }",
            "}",
            "",
        ]
        state = "enabled"
    else:
        lines = [
            "package com.henry.appmanager;",
            "",
            "/** 开源自编译默认空桩（未配置 EX_KEY_FILE）。 */",
            "final class ExKey {",
            "    static boolean enabled() { return false; }",
            "    static byte[] get() { return null; }",
            "    private ExKey() { }",
            "}",
            "",
        ]
        state = "stub"
    with open(os.path.join(out_dir, "ExKey.java"), "w", encoding="utf-8", newline="\n") as f:
        f.write("\n".join(lines))
    return state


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
    html = html.replace("__VERSION_CODE__", mc.group(1) if mc else "0")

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
        "    private BuildCfg() { }",
        "}",
        "",
    ]
    with open(os.path.join(PKG_DIR, "BuildCfg.java"), "w", encoding="utf-8", newline="\n") as f:
        f.write("\n".join(cfg))

    ex_state = _write_ex_key_java(args.gen_out)

    print("index.html   %d 字节" % out_len)
    print("AppNames.java %d 条映射" % len(pairs))
    print("BuildCfg.java AUTO_LANG=%s IS_MULTI=%s  ExKey=%s" % (auto_lang, is_multi, ex_state))
    return 0


if __name__ == "__main__":
    sys.exit(main())
