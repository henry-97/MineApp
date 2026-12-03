#!/usr/bin/env python3
# -*- coding: utf-8 -*-
"""从 webui/frontend.py 生成 APK 需要的资源。

产出：
  assets/index.html      —— 原样提取前端，仅注入一层 fetch→Java 桥接的 shim
  src/java/.../AppNames.java —— 包名到中文名的映射

这样前端逻辑（排序、持久化、交互）只存在一份，不产生第二份实现。
"""
import os
import re
import sys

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
      // 🔴 不能 resolve({}) —— 空对象会被上层当成「操作失败」，把
      //    「Java 接口没注册/签名不对」这种硬错误伪装成业务失败。
      catch (e) { delete pending[id]; resolve({ok:false, bridgeError:method}); }
    });
  }
  window.fetch = function(url, opts){
    var body = {};
    if (opts && opts.body) { try { body = JSON.parse(opts.body); } catch (e) {} }
    var pkgs = JSON.stringify(body.pkgs || []);
    var p;
    if (url.indexOf('/api/list') === 0) p = call('list', '');
    else if (url.indexOf('/api/freeze') === 0) p = call('freeze', pkgs);
    else if (url.indexOf('/api/unfreeze') === 0) p = call('unfreeze', pkgs);
    else if (url.indexOf('/api/restrict') === 0) p = call('restrict', pkgs);
    else if (url.indexOf('/api/unrestrict') === 0) p = call('unrestrict', pkgs);
    else if (url.indexOf('/api/perf') === 0) p = call('perf', body.on ? '1' : '0');
    else if (url.indexOf('/api/usage') === 0) p = call('usage', '');
    else if (url.indexOf('/api/tune') === 0) p = call('tune', body.k || '');
    else if (url.indexOf('/api/millet') === 0) p = call('millet', body.csv || '');
    else if (url.indexOf('/api/name') === 0) p = call('name', body.name || '');
    else if (url.indexOf('/api/icon') === 0) p = call('icon', body.key || '');
    else if (url.indexOf('/api/kill') === 0) p = call('kill', (body.pkg || '') + '|' + (body.pss || 0));
    // 🔴 查找应用相关：这两个接口漏了会让「点定位没反应」—— shim 匹配不到就走
    //    else 分支返回空对象，前端拿 d.found === undefined 后什么都不做，完全静默
    else if (url.indexOf('/api/locate') === 0) p = call('locate',
        (body.label || '') + '|' + (body.hint || '') + '|' +
        (body.page == null ? -1 : body.page) + '|' +
        (body.found || '') + '|' + (body.nf || '') + '|' + (body.pkg || ''));
    else if (url.indexOf('/api/buildindex') === 0) p = call('buildindex', body.classic ? 'classic' : '');
    // 🔴 aotsync 必须排在 aot 前面：'/api/aotsync'.indexOf('/api/aot') === 0，
    // 顺序反了会被当成 aot 接口（编译），拿到的是 ok/aot/skipped/status/msg
    else if (url.indexOf('/api/aotsync') === 0) p = call('aotsync', '');
    else if (url.indexOf('/api/aot') === 0) p = call('aot', (body.pkg || '') + '|' + (body.on ? '1' : '0'));
    else if (url.indexOf('/api/setport') === 0) p = call('setport', String(body.port == null ? '' : body.port));
    else if (url.indexOf('/api/chanstate') === 0) p = call('chanstate', '');
    else if (url.indexOf('/api/setchan') === 0) p = call('setchan', body.chan || '');
    else if (url.indexOf('/api/shizukustate') === 0) p = call('shizukustate', '');
    else if (url.indexOf('/api/shizukuask') === 0) p = call('shizukuask', '');
    else if (url.indexOf('/api/a11ystate') === 0) p = call('a11ystate', '');
    else if (url.indexOf('/api/a11ysettings') === 0) p = call('a11ysettings', '');
    else if (url.indexOf('/api/wifisettings') === 0) p = call('wifisettings', '');
    else if (url.indexOf('/api/setnight') === 0) p = call('setnight', body.dark ? '1' : '0');
    else if (url.indexOf('/api/refreshstat') === 0) p = call('refreshstat', '');
    else if (url.indexOf('/api/riskok') === 0) p = call('riskok', '');
    else if (url.indexOf('/api/procs') === 0) p = call('procs', String(body.pkg || ''));
    else if (url.indexOf('/api/riskagree') === 0) p = call('riskagree', '');
    // 注意顺序：historylimit / historyclear 必须先于 history 匹配，
    // 否则会被 '/api/history' 前缀吃掉
    else if (url.indexOf('/api/historylimit') === 0) p = call('historylimit', String(body.limit === undefined ? '' : body.limit));
    else if (url.indexOf('/api/historyclear') === 0) p = call('historyclear', '');
    else if (url.indexOf('/api/history') === 0) p = call('history', '');
    else if (url.indexOf('/api/relaylist') === 0) p = call('relaylist', '');
    else if (url.indexOf('/api/relayset') === 0) p = call('relayset', String((body.pkg || '') + '|' + (body.on ? '1' : '0')));
    else if (url.indexOf('/api/update') === 0) p = call('update', '');
    else if (url.indexOf('/api/notice') === 0) p = call('notice', '');
    else if (url.indexOf('/api/aotkeep') === 0) p = call('aotkeep', body.on ? '1' : '0');
    else if (url.indexOf('/api/aotstate') === 0) p = call('aotstate', '');
    else if (url.indexOf('/api/design') === 0) p = call('design', String(body.mah || 0));
    else if (url.indexOf('/api/opensetting') === 0) p = call('opensetting', String(body.k || ''));
    else if (url.indexOf('/api/battsettings') === 0) p = call('battSettings', '');
    else if (url.indexOf('/api/keepalive') === 0) p = call('keepalive', '');
    else if (url.indexOf('/api/installupdate') === 0) p = call('installupdate', String(body.url || ''));
    else if (url.indexOf('/api/installprogress') === 0) p = call('installprogress', '');
    else if (url.indexOf('/api/hiderecents') === 0) p = call('hiderecents', body.on ? '1' : '0');
    else p = Promise.resolve({});
    return p.then(function(d){
      return { ok: true, json: function(){ return Promise.resolve(d); } };
    });
  };
})();
</script>
"""


def minify(html: str) -> str:
    """压缩写进 APK 的那份 HTML。

    只做三件**不会改变语义**的事：去掉行首缩进、去掉空行、去掉独占一行的
    `//` 注释。前端源码（termux/webui/frontend.py）一个字都不动 ——
    那里的注释是我们自己的说明文档，压缩只发生在打包产物上。

    为什么不做真正的 JS 压缩（去分号、改变量名）：这份 HTML 是 WebView 里
    直接跑的唯一实现，压缩器一出错就是整页白屏，省下来的几 KB 不值得。
    """
    out = []
    for line in html.split("\n"):
        s = line.strip()
        if not s:
            continue
        if s.startswith("//"):
            continue          # 整行注释才删；行尾注释留着（可能是 URL 的一部分）
        out.append(s)
    return "\n".join(out)


def main() -> int:
    src = open(SRC, encoding="utf-8").read()

    m = re.search(r"HTML = r'''(.*?)'''\n", src, re.S)
    if not m:
        print("未找到 HTML 块")
        return 1
    html = m.group(1)

    # 在 <body> 之后注入桥接 shim，保证先于页面脚本执行
    idx = html.find("<body>")
    if idx < 0:
        print("未找到 <body>")
        return 1
    idx += len("<body>")
    html = html[:idx] + SHIM + html[idx:]

    # Android WebView 里 env(safe-area-inset-*) 恒为 0，
    # 改为优先读 CSS 变量（由 MainActivity 按真实 insets 注入），回退到 env()。
    html = html.replace("env(safe-area-inset-top)", "var(--sat, env(safe-area-inset-top))")
    html = html.replace("env(safe-area-inset-bottom)", "var(--sab, env(safe-area-inset-bottom))")

    # 版本号以 AndroidManifest.xml 为唯一真源，别在前端再写一份（迟早对不上）
    man = open(os.path.join(BASE, "src", "AndroidManifest.xml"), encoding="utf-8").read()
    mv = re.search(r'android:versionName="([^"]+)"', man)
    ver = mv.group(1) if mv else "?"
    html = html.replace("__APP_VERSION__", ver)
    # versionCode 也注入：风险提示要"每次安装只确认一次"，只能按 versionCode 判断
    mc = re.search(r'android:versionCode="(\d+)"', man)
    html = html.replace("__VERSION_CODE__", mc.group(1) if mc else "0")

    os.makedirs(os.path.join(BASE, "assets"), exist_ok=True)
    raw = len(html.encode("utf-8"))
    html = minify(html)
    print("index.html  %d -> %d 字节（省 %d）"
          % (raw, len(html.encode("utf-8")), raw - len(html.encode("utf-8"))))
    with open(os.path.join(BASE, "assets", "index.html"), "w", encoding="utf-8", newline="\n") as f:
        f.write(html)

    # ---- 包名映射 ----
    m = re.search(r"APP_NAMES = \{(.*?)\n\}", src, re.S)
    if not m:
        print("未找到 APP_NAMES")
        return 1
    pairs = re.findall(r'"([^"]+)"\s*:\s*"([^"]+)"', m.group(1))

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
    ]
    for k, v in pairs:
        lines.append('        MAP.put("%s", "%s");' % (k, v))
    lines += ["    }", "", "    private AppNames() { }", "}", ""]

    os.makedirs(PKG_DIR, exist_ok=True)
    with open(os.path.join(PKG_DIR, "AppNames.java"), "w", encoding="utf-8", newline="\n") as f:
        f.write("\n".join(lines))
    # ---- 「自动」档语言：以 frontend.py 的 AUTO_LANG 为唯一真源 ----
    ma = re.search(r"var AUTO_LANG = '(\w+)';", src)
    auto_lang = ma.group(1) if ma else "en"
    # 迁移包（mig1/mig2）：包名与现役版相同，开机后自动把自己迁到 .next
    edition = (sys.argv[1] if len(sys.argv) > 1 else "main").lower()
    migrate = edition in ("mig1", "mig2")
    cfg = [
        "package com.henry.appmanager;",
        "",
        "/** 由 tools/gen_assets.py 从 frontend.py 的 AUTO_LANG 自动生成，请勿手改。 */",
        "public final class BuildCfg {",
        "    /** 「自动」档固定用的名称语言：en = 英文名，zh = 中文名。发布时改 frontend.py */",
        "    public static final String AUTO_LANG = \"%s\";" % auto_lang,
        "",
        "    /** true = 迁移包（build.sh mig1 / mig2）：启动后自动把用户搬到 .next */",
        "    public static final boolean MIGRATE = %s;" % ("true" if migrate else "false"),
        "",
        "    private BuildCfg() { }",
        "}",
        "",
    ]
    with open(os.path.join(PKG_DIR, "BuildCfg.java"), "w", encoding="utf-8", newline="\n") as f:
        f.write("\n".join(cfg))

    print("index.html   %d 字节" % len(html.encode("utf-8")))
    print("AppNames.java %d 条映射" % len(pairs))
    print("BuildCfg.java AUTO_LANG=%s MIGRATE=%s" % (auto_lang, migrate))
    return 0


if __name__ == "__main__":
    sys.exit(main())
