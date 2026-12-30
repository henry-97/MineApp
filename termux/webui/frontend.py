#!/usr/bin/env python3
# -*- coding: utf-8 -*-
"""
应用管理器 · 前端源码（唯一真源）

本文件不直接运行，只作为构建输入。`appmanager/tools/gen_assets.py` 从这里抽两样东西：

  1. HTML 块        → 注入 fetch → Java 桥的 shim，打包成 assets/index.html
  2. APP_NAMES 映射 → 生成 AppNames.java（包名 → 中文名）

历史上这里还有一个独立的 HTTP 服务端（Termux 免 root 形态），
该分发形态已废弃，服务端代码于 2026-10-31 删除，只保留前端源码本身。
"""

APP_NAMES = {
    "com.tencent.mm": "微信",
    "com.tencent.mobileqq": "QQ",
    "com.tencent.wework": "企业微信",
    "com.alibaba.android.rimet": "钉钉",
    "com.eg.android.AlipayGphone": "支付宝",
    "com.taobao.taobao": "淘宝",
    "com.taobao.idlefish": "闲鱼",
    "com.taobao.trip": "飞猪",
    "com.taobao.etao": "一淘",
    "com.jingdong.app.mall": "京东",
    "com.xunmeng.pinduoduo": "拼多多",
    "com.achievo.vipshop": "唯品会",
    "com.sankuai.meituan": "美团",
    "com.sankuai.meituan.takeoutnew": "美团外卖",
    "com.cainiao.wireless": "菜鸟",
    "com.tencent.qqlive": "腾讯视频",
    "com.qiyi.video": "爱奇艺",
    "com.youku.phone": "优酷",
    "tv.danmaku.bili": "哔哩哔哩",
    "com.ss.android.ugc.aweme": "抖音",
    "com.ss.android.ugc.aweme.lite": "抖音极速版",
    "com.smile.gifmaker": "快手",
    "com.kuaishou.nebula": "快手极速版",
    "com.xingin.xhs": "小红书",
    "com.zhihu.android": "知乎",
    "com.sina.weibo": "微博",
    "com.netease.cloudmusic": "网易云音乐",
    "com.tencent.qqmusic": "QQ音乐",
    "com.spotify.music": "Spotify",
    "com.google.android.gms": "Google 服务",
    "com.android.vending": "Google Play",
    "com.whatsapp": "WhatsApp",
    "com.facebook.katana": "Facebook",
    "com.facebook.orca": "Messenger",
    "com.instagram.android": "Instagram",
    "com.autonavi.minimap": "高德地图",
    "com.baidu.BaiduMap": "百度地图",
    "com.dragon.read": "番茄小说",
    "com.mybank.android.phone": "网商银行",
    "com.antfortune.wealth": "蚂蚁财富",
    "com.unionpay": "云闪付",
    "com.carriez.flutter_hbb": "RustDesk",
    "com.v2ray.ang": "v2rayNG",
    "org.jellyfin.mobile": "Jellyfin",
    "com.microsoft.office.outlook": "Outlook",
    "com.tencent.ima": "腾讯ima",
    "com.xiaomi.market": "小米应用商店",
    "com.xiaomi.smarthome": "米家",
    "com.mi.health": "小米运动健康",
    "com.miui.home": "系统桌面",
    "com.miui.gallery": "相册",
    "com.miui.securitycenter": "安全中心",
    "com.miui.powerkeeper": "电量与性能",
    "com.miui.voiceassist": "小爱同学",
    "com.miui.personalassistant": "智能助理",
    "com.milink.service": "小米互联",
    "com.xiaomi.aicr": "AI 认知服务",
    "com.xiaomi.mi_connect_service": "小米妙享",
    "com.miui.analytics": "系统分析",
    "com.miui.hybrid": "快应用框架",
    "com.termux": "Termux",
}


HTML = r'''<!DOCTYPE html>
<html lang="zh-CN">
<head>
<meta charset="utf-8">
<meta name="viewport" content="width=device-width,initial-scale=1,viewport-fit=cover">
<meta name="theme-color" content="#0f6e56">
<title>Mine App</title>
<script>
/* 首帧前先套主题，避免闪白 */
try{
  var _t = localStorage.getItem('theme') || 'auto';
  var _sn = (typeof Bridge !== 'undefined' && typeof Bridge.sysnight === 'function')
    ? (Bridge.sysnight() === 1)
    : (window.matchMedia && window.matchMedia('(prefers-color-scheme: dark)').matches);
  var _d = _t === 'dark' || (_t === 'auto' && _sn);
  if (_d) document.documentElement.className = 'dark';
}catch(e){}
</script>
<style>
:root{--bg:#faf9f6;--card:#fff;--ink:#1c1c1a;--ink2:#5f5e5a;--ink3:#888780;--line:#e3e1da;
--track:#dcdad3;
--red:#a32d2d;--redbg:#fcebeb;--green:#3b6d11;--greenbg:#eaf3de;--blue:#185fa5;--bluebg:#e6f1fb}
/* 主题：html.dark 由设置页切换；未设置时跟随系统 */
html.dark{--bg:#141413;--card:#1e1e1c;--ink:#f0efe8;--ink2:#a8a69e;
--ink3:#7a7870;--line:#33322e;--track:#3b3a36;--redbg:#3a1f1f;--greenbg:#25301a;--bluebg:#17293a}
html.dark li.restricted{background:#2e2a1c}
html.dark li.grp-hdr.grp-frozen{background:#341b1b}
html.dark li.grp-hdr.grp-restricted{background:#2a2618}
html.dark .tag.f{background:#4a2222;border-color:#6b3030}
html.dark .tag.w{background:#3a2a12;color:#fac775}
*{box-sizing:border-box;-webkit-tap-highlight-color:transparent}
html,body{margin:0;padding:0;height:100%}
body{background:var(--bg);color:var(--ink);font-family:system-ui,-apple-system,"PingFang SC","Microsoft YaHei",sans-serif;
font-size:17px;line-height:1.55;display:flex;flex-direction:column;overflow:hidden;
touch-action:manipulation;-webkit-text-size-adjust:100%}
header{position:relative;flex:none;z-index:10;background:var(--bg);padding:calc(10px + env(safe-area-inset-top)) 16px 8px;
border-bottom:0.5px solid var(--line)}
.hd{display:flex;align-items:center;gap:8px;margin-bottom:3px}
h1{font-size:19px;font-weight:600;margin:0;letter-spacing:-.01em}
#stat{font-size:11.5px;color:var(--ink3);white-space:nowrap}
.subline{display:flex;align-items:baseline;gap:10px;margin:0 0 9px}
.banner{display:flex;flex-direction:column;gap:3px;margin:0 0 10px;padding:9px 12px;
border-radius:10px;background:var(--redbg);border:0.5px solid #eec2c2;line-height:1.4}
.banner b{font-size:13px;font-weight:600;color:var(--red)}
.banner .fix{font-size:11.5px;color:var(--ink2);font-family:ui-monospace,monospace;word-break:break-all}
.banner .guide{font-size:12.5px;color:#185fa5;text-decoration:underline;margin-top:1px}
.banner-actions{display:flex;flex-direction:column;gap:6px;margin-top:4px}
.banner-act{width:100%;min-height:38px;padding:8px 12px;border-radius:9px;font-size:13px;
font-weight:500;line-height:1.2;white-space:normal}
.banner-act.primary{background:#0f6e56;color:#fff;border:0.5px solid #0f6e56}
.banner-act.pc{background:var(--card);color:var(--ink);border:0.5px solid var(--line)}
.banner-act code{font-family:ui-monospace,monospace;font-size:12px}
/* 断连时的安抚说明：跟 hint 同一行距，但不走等宽字体，读起来是「人话」不是命令 */
.banner .safe{font-size:11.5px;color:var(--ink2);line-height:1.5}
#battery:active{opacity:.55}
.info-title{font-size:15px;font-weight:600;color:var(--ink);margin:0 0 10px}
.info-t{font-size:13px;color:var(--ink2);line-height:1.7;margin-bottom:10px}
.info-kv{display:flex;justify-content:space-between;align-items:baseline;font-size:13px;
padding:7px 0;border-bottom:0.5px solid var(--line);color:var(--ink2)}
.info-kv b{color:var(--ink);font-weight:600}
.info-sub{font-size:11.5px;color:var(--ink3);margin-left:6px}
.info-step{display:flex;gap:9px;font-size:13px;color:var(--ink2);line-height:1.6;margin-bottom:9px}
.info-step b:first-child{flex:none;width:19px;height:19px;border-radius:50%;background:var(--bg);
border:0.5px solid var(--line);color:var(--ink);font-size:11.5px;font-weight:600;
display:flex;align-items:center;justify-content:center;margin-top:1px}
.info-step>span{flex:1;min-width:0}
.info-step code{white-space:nowrap;display:inline-block;background:var(--bg);padding:1px 6px;border-radius:5px;
font-family:ui-monospace,monospace;font-size:12px;color:var(--ink)}
/* 🔴 所有说明性灰字统一 11.5px：以前 .info-note 是 12px、.idx-note 是 11.5px，
   同一屏里两种字号并排，肉眼能看出「这句比那句大一号」。 */
.info-note{font-size:11.5px;color:var(--ink3);line-height:1.65;margin-top:12px;
padding-top:10px;border-top:0.5px solid var(--line)}
/* 自定义端口：默认只露一行「…点此设置」，点开才展开输入框 ——
   旧用户不点就永远看不到，避免打扰 */
.info-port{font-size:12.5px;color:var(--ink3);margin-top:10px;line-height:1.6}
.info-port a{color:#185fa5;text-decoration:underline}
#portBox{margin-top:8px;display:flex;flex-wrap:wrap;gap:8px;align-items:center}
#portIn{width:96px;height:32px;padding:0 9px;font-size:14px;border-radius:8px;
border:0.5px solid var(--line);background:var(--card);color:var(--ink);
outline:none;-webkit-appearance:none}
/* 🔴 必须显式覆盖 min-height / font-size / font-weight / padding：
   全局 button 是 min-height:52px、font-size:16px、padding:14px 20px（给大按钮用的），
   只写 padding 和字号会让按钮被撑到 52px 高，跟 32px 的输入框严重不协调 */
#portSave{height:32px;min-height:32px;padding:0 14px;font-size:13px;font-weight:500;
line-height:1;border-radius:8px;border:0.5px solid var(--line);
background:var(--card);color:var(--ink);cursor:pointer}
#portSave:active{background:var(--bg)}
.port-range{flex:1 0 100%;font-size:11.5px;color:var(--ink3);line-height:1.55}
.refresh{flex:none;width:36px;height:36px;min-height:36px;padding:0;border-radius:50%;
background:var(--card);border:0.5px solid var(--line);color:var(--ink2);
font-size:17px;line-height:1;display:flex;align-items:center;justify-content:center;margin-left:auto}
.refresh:active{background:var(--bg)}
.sw-text{font-size:11.5px;color:var(--ink3);flex:none}
.sw-group{display:flex;align-items:center;gap:5px;margin-left:10px;flex:none}
#perfSwitch .slider::after{content:"";position:absolute;top:-11px;bottom:-11px;left:-2px;right:-2px;cursor:pointer}
.switch input:disabled + .slider{opacity:.55}
.bolt{flex:none;width:10px;height:14px;fill:#f0a020;display:block}
#btnTune{display:flex;align-items:center;gap:3px;padding:6px 2px;border-radius:8px}
#btnTune:active{background:var(--bg);opacity:.7}
.sheet{position:fixed;top:0;right:0;bottom:0;left:0;background:var(--bg);z-index:50;display:none;flex-direction:column}
#alert{z-index:55}
.sheet.show{display:flex}
/* 设置页走「侧滑翻页」而不是弹出：右滑从左侧推入，左滑退回主界面 */
#settings{display:flex;visibility:hidden;transform:translateX(-100%);
transition:transform .26s cubic-bezier(.22,.8,.28,1),visibility .26s;
box-shadow:2px 0 18px rgba(0,0,0,.10)}
#settings.show{visibility:visible;transform:translateX(0)}
.sheet-hd{display:flex;align-items:center;padding:calc(14px + env(safe-area-inset-top)) 16px 10px;
border-bottom:0.5px solid var(--line)}
.sheet-hd h2{font-size:17px;font-weight:600;margin:0}
.sheet-hd .close{margin-left:auto;width:34px;height:34px;min-height:34px;padding:0;border-radius:50%;
background:var(--card);border:0.5px solid var(--line);font-size:18px;color:var(--ink2)}
/* 操作历史列表 */
.his-item{padding:10px 0;border-bottom:0.5px solid var(--line)}
.his-item:last-child{border-bottom:0}
/* 本机 APK / .apk.1 通过 ADB 直接安装卡片 */
.apk-card{background:var(--card);border:0.5px solid var(--line);border-radius:12px;
padding:12px 14px;margin:6px 0 14px}
.apk-title{font-size:14.5px;font-weight:600;color:var(--ink)}
.apk-sub{font-size:11.5px;color:var(--ink3);line-height:1.55;margin-top:4px}
.apk-btn{width:100%;margin-top:10px;min-height:38px;padding:8px 14px;border-radius:10px;
background:#0f6e56;color:#fff;border:0;font-size:14px;font-weight:600;
display:flex;align-items:center;justify-content:center;gap:7px}
.apk-btn:active{opacity:.86}
.apk-btn:disabled{opacity:.55}
.apk-stat{margin-top:10px;padding:9px 11px;border-radius:9px;font-size:12px;line-height:1.5;
background:var(--bg);border:0.5px solid var(--line);color:var(--ink2);word-break:break-word}
.apk-stat.ok{background:var(--greenbg);border-color:rgba(59,109,17,.25);color:var(--green)}
.apk-stat.err{background:var(--redbg);border-color:rgba(163,45,45,.28);color:var(--red)}
html.dark .apk-stat.ok{border-color:#3d5728;color:#9ad16d}
html.dark .apk-stat.err{border-color:#6b3030;color:#f28b82}
.apk-stat-t{font-weight:600;font-size:12.5px}
.apk-stat-m{font-size:11.5px;opacity:.88;margin-top:2px;font-family:ui-monospace,monospace}
.apk-stat-d{font-size:11px;opacity:.82;margin-top:3px;font-family:ui-monospace,monospace}
.relay-sec{display:flex;align-items:baseline;gap:8px;padding:4px 0 6px;border-bottom:0.5px solid var(--line)}
.relay-sec-t{font-size:13px;font-weight:600;color:var(--ink2);flex:none}
.relay-sec-s{font-size:11.5px;color:var(--ink3);flex:1;min-width:0;overflow:hidden;
text-overflow:ellipsis;white-space:nowrap}
/* 授权列表：一行一个应用 + 右侧开关 */
.relay-row{display:flex;align-items:center;gap:10px;padding:9px 0;border-bottom:0.5px solid var(--line)}
.relay-row:last-child{border-bottom:0}
.relay-info{flex:1;min-width:0}
.relay-name{font-size:14.5px;color:var(--ink);overflow:hidden;text-overflow:ellipsis;white-space:nowrap}
.relay-pkg{font-size:11.5px;color:var(--ink3);margin-top:2px;overflow:hidden;
text-overflow:ellipsis;white-space:nowrap}
.his-l1{display:flex;align-items:center;gap:10px}
.his-name{font-size:14.5px;color:var(--ink);flex:1;min-width:0;overflow:hidden;
text-overflow:ellipsis;white-space:nowrap}
.his-op{flex:none;font-size:11px;padding:1.5px 8px;border-radius:8px}
.op-freeze{color:var(--red);background:var(--redbg)}
.op-unfreeze{color:var(--green);background:var(--greenbg)}
.op-shortcut{color:#185fa5;background:#e6f1fb}
.op-restrict{color:#854f0b;background:#faeeda}
.op-unrestrict{color:var(--green);background:var(--greenbg)}
/* 深色模式跟随「已限制」胶囊（.tag.w）的暗色配色 */
html.dark .op-restrict{background:#3a2a12;color:#fac775}
html.dark .op-shortcut{background:#162a3d;color:#7ec4ff}
.his-l2{font-size:11.5px;color:var(--ink3);margin-top:3px;overflow:hidden;
text-overflow:ellipsis;white-space:nowrap}
.his-empty{font-size:13.5px;color:var(--ink3);text-align:center;padding:30px 0}
.hd-save{margin-left:auto;min-height:34px;padding:0 15px;border-radius:9px;font-size:15px;
font-weight:600;color:#fff;background:#0f6e56}
.hd-save:active{opacity:.85}
#milletClose{margin-left:4px}
/* 标题旁的 ⓘ 点开才展开说明，不占常驻空间 */
.sheet-hd h2{display:flex;align-items:center;gap:5px}
.sheet-hd h2 .i-dot{cursor:pointer;padding:2px 0}
.panel-loading{padding:48px 16px;text-align:center;font-size:13px;color:var(--ink3);letter-spacing:.3px}
.millet-note{font-size:11.5px;color:var(--ink3);line-height:1.6;background:var(--bg);
margin:8px 16px 0;padding:9px 12px;border-radius:10px}
.sheet-body{flex:1;overflow-y:auto;padding:8px 16px calc(16px + env(safe-area-inset-bottom))}
/* 滚动条：Android WebView 默认几乎看不见，显式画一条细的 —— 拖动时能看出当前位置，
   也提示「这里还能往下滑」。主列表和弹窗共用同一套。 */
.sheet-body::-webkit-scrollbar,#list::-webkit-scrollbar{width:3px}
.sheet-body::-webkit-scrollbar-track,#list::-webkit-scrollbar-track{background:transparent}
.sheet-body::-webkit-scrollbar-thumb,#list::-webkit-scrollbar-thumb{background:var(--ink3);border-radius:2px}
.sheet-body::-webkit-scrollbar-thumb:active,#list::-webkit-scrollbar-thumb:active{background:var(--ink2)}
.trow{display:flex;align-items:center;gap:12px;padding:13px 0;border-bottom:0.5px solid var(--line)}
.trow .tl{font-size:15px;color:var(--ink)}
.trow .ts{font-size:11.5px;color:var(--ink3);margin-top:3px}
.trow.disabled{opacity:.45}
.trow .tv{font-size:13px;color:var(--ink3);font-family:ui-monospace,monospace}
.tsect{font-size:12px;color:var(--ink3);margin:18px 0 2px}
/* 所有按钮一套尺寸：字号 15px、高 28px。 */
.edit{flex:none;font-size:15px;min-height:28px;padding:0 14px;border-radius:8px;
background:var(--card);border:0.5px solid var(--line);color:var(--ink2)}
.switch{position:relative;display:inline-block;width:38px;height:22px;flex:none}
.switch input{display:none}
.switch .slider{position:absolute;top:0;right:0;bottom:0;left:0;background:var(--line);border-radius:22px;
transition:background .18s}
.switch .slider:before{content:"";position:absolute;width:18px;height:18px;left:2px;top:2px;
background:#fff;border-radius:50%;transition:transform .18s;box-shadow:0 1px 2px rgba(0,0,0,.18)}
.switch input:checked + .slider{background:#0f6e56}
.switch input:checked + .slider:before{transform:translateX(16px)}
.refresh:disabled{opacity:.4}
input[type=search]{width:100%;padding:11px 14px;font-size:13px;border:0.5px solid var(--line);
border-radius:12px;background:var(--card);color:var(--ink);outline:none;-webkit-appearance:none}
input[type=search]:focus{border-color:var(--blue)}
ul{list-style:none;margin:0;padding:0}
li{display:flex;align-items:center;gap:14px;padding:15px 18px;min-height:68px;border-bottom:0.5px solid var(--line);
background:var(--card);cursor:pointer}
li:active{background:var(--bg)}
li.frozen{background:var(--redbg)}
li.restricted{background:#fdf8ec}
.chk{flex:none;width:28px;height:28px;border-radius:8px;border:1.5px solid var(--ink3);
display:flex;align-items:center;justify-content:center;font-size:14px;color:#fff;transition:background .12s,border-color .12s,box-shadow .12s}
li.on .chk{background:var(--blue);border-color:var(--blue)}
#list.multi-sel .chk{border-color:var(--blue);box-shadow:0 0 0 2px rgba(24,95,165,.10)}
#list.drag-sel{user-select:none;-webkit-user-select:none}
#list.drag-sel li.drag-hit .chk{transform:scale(1.06)}
.meta{flex:1;min-width:0}
.row-body{flex:1;min-width:0;display:flex;flex-direction:column}
.row-top{display:flex;align-items:center;justify-content:space-between;gap:10px;min-width:0}
.row-bot{display:flex;align-items:center;justify-content:space-between;gap:10px;margin-top:1px;min-width:0}
.bot-l{flex:1;min-width:0}
.name{flex:1;display:flex;align-items:center;gap:7px;font-size:17px;min-width:0}
.name .nm{overflow:hidden;text-overflow:ellipsis;white-space:nowrap}
#list li[data-pkg]{padding-top:13px;padding-bottom:13px}
#list .name{font-size:16px;line-height:1.5}
#list .pkg{margin-top:0;line-height:1.45}
#list .mem{margin-top:1px}
#list.pics li[data-pkg]:not(.no-pic) .nm{position:relative;padding-left:calc(1.5em + 2px)}
#list.pics li[data-pkg]:not(.no-pic) .nm:before{content:"";position:absolute;left:0;top:0;width:1.5em;height:1.5em;
background:var(--pic,none) right center/contain no-repeat;pointer-events:none}
#iconSec{display:flex;align-items:center;flex-wrap:wrap;gap:6px 10px;margin-bottom:12px}
#iconSec label{display:flex;align-items:center;gap:7px;margin-left:auto;font-size:13px;min-height:30px}
#iconSec .switch input{display:block;position:absolute;inset:0;width:100%;height:100%;opacity:0;margin:0;cursor:pointer;z-index:1}
#iconSec input:focus-visible+.slider{outline:2px solid var(--blue);outline-offset:2px}
.pkg{font-size:12.5px;color:var(--ink3);font-family:ui-monospace,monospace;white-space:nowrap;
overflow:hidden;text-overflow:ellipsis;margin-top:1px}
.mem{position:relative;font-size:12px;color:var(--ink2);margin-top:2px;line-height:1.45}
/* 副行按独立信息项自动换行，绝不把唤醒次数或进程数截成省略号；
   负左边距 + 外层裁剪隐藏每行首项左侧的「·」，换行后第二行行首不会出现孤立圆点 */
.mem-w{overflow:hidden}
.mem-t{display:flex;flex-wrap:wrap;align-items:center;row-gap:1px;margin-left:-10px}
.mem-i{display:inline-flex;align-items:center;white-space:nowrap;flex:none}
.mem-i::before{content:'·';width:10px;text-align:center;color:var(--ink3);flex:none}
.mem .ago{color:var(--ink3);font-family:ui-monospace,monospace}
.mem .pwr{color:var(--ink2);font-family:ui-monospace,monospace}
.mem .pwr.hi{color:#b45309;font-weight:600}
html.dark .mem .pwr.hi{color:#f5b041}
li.grp-hdr{min-height:44px;padding:10px 18px;gap:10px;justify-content:space-between;
background:var(--bg);border-bottom:0.5px solid var(--line);user-select:none}
li.grp-hdr.grp-frozen{background:var(--redbg)}
li.grp-hdr.grp-restricted{background:#fdf8ec}
.grp-l{display:flex;align-items:center;gap:8px;min-width:0}
.grp-cnt{font-size:13px;color:var(--ink2);font-family:ui-monospace,monospace}
.grp-sel{font-size:11.5px;color:var(--blue);font-weight:600}
.grp-chev{width:15px;height:15px;color:var(--ink3);flex:none;transition:transform .16s}
li.grp-hdr.open .grp-chev{transform:rotate(90deg)}
/* 多进程标记：蓝色可点，点开看进程明细。
   用 inline-flex 让文字和箭头自动垂直居中 —— 之前靠 vertical-align 微调，
   不同字号下总会差一点；flex 的 align-items:center 是真正的中线对齐 */
.mem .proc-btn{display:inline-flex;align-items:center;flex:none;white-space:nowrap;
color:var(--blue);font-family:ui-monospace,monospace;cursor:pointer}
.mem .proc-btn .chev{width:12px;height:12px;margin-left:2px;flex:none;
transition:transform .15s}
.mem .proc-btn.open{color:var(--ink3)}
.mem .proc-btn.open .chev{transform:rotate(90deg)}
/* 进程展开区：必须 display:block —— 全局 li 是 flex，不覆盖的话
   几行进程会被横向并排，超出部分直接看不见。
   min-height:0 同理：全局 li 有 min-height:68px，一行进程也会撑出 68px 的大空白 */
.proc-wrap{display:block;list-style:none;background:var(--card);min-height:0;
padding:4px 14px 8px 44px;position:relative}
/* 用 grid 定列：名称吃剩余宽度，时间/内存/oom 按内容自适应 ——
   max-content 会取该列所有行里最宽的内容，所以多行之间照样对齐，
   又不会像固定宽度那样留出一大块空白 */
.proc-row{display:grid;grid-template-columns:6px minmax(0,1fr) max-content max-content max-content;
gap:10px;align-items:center;padding:5px 0;font-size:12px;
font-family:ui-monospace,monospace;color:var(--ink3)}
/* 点默认透明：不活跃的进程不放灰点，但保留这一列的宽度，多行名称才对齐 */
.proc-dot{width:6px;height:6px;border-radius:50%;background:transparent}
.proc-dot.live{background:#12b76a;box-shadow:0 0 0 2px rgba(18,183,106,.16);
animation:dotPulse 2.2s ease-in-out infinite}
.proc-nm{min-width:0;overflow:hidden;text-overflow:ellipsis;white-space:nowrap;color:var(--ink2)}
.proc-cpu{text-align:right;color:var(--ink3)}
.proc-mem{text-align:right;color:var(--ink3)}
.proc-oom{text-align:right;color:var(--ink3)}
/* 空状态：整行一个文本，不套 grid —— 套了会被压进 6px 的第一列，只剩半个字 */
.proc-empty{padding:5px 0;font-size:12px;font-family:ui-monospace,monospace;color:var(--ink3)}
.msearch{padding:10px 16px 0}
.tag{flex:none;font-size:12px;padding:4px 10px;border-radius:20px;background:var(--bg);color:var(--ink3)}
.tag.f{background:#f9dcdc;color:var(--red);border:0.5px solid #eec2c2}
.rt{flex:none;display:flex;flex-direction:column;align-items:flex-end;gap:5px}
/* AOT 开关：已预编译 = 绿色划开；编译中 = 轨道变进度条 */
.aot-sw{flex:none;position:relative;display:block;width:44px;height:26px;border-radius:13px;
background:var(--track);transition:background .16s;overflow:hidden}
.aot-sw::after{content:'';position:absolute;top:3px;left:3px;width:20px;height:20px;border-radius:50%;
background:#fff;box-shadow:0 1px 3px rgba(0,0,0,.22);transition:transform .16s ease,opacity .12s}
.aot-sw.on{background:#0f6e56}
.aot-sw.on::after{transform:translateX(18px)}
.aot-sw .fill{position:absolute;left:0;top:0;bottom:0;width:0;background:#0f6e56;opacity:.5;
transition:width .2s linear}
.aot-sw.busy::after{transform:translateX(18px);opacity:0}
/* 编译中：百分比画在轨道内部，不占用左侧 AOT 标签的位置 */
.aot-sw .pct{position:absolute;left:0;right:0;top:0;bottom:0;display:none;
align-items:center;justify-content:center;font-size:10px;font-weight:600;
color:#0b3b2e;font-family:ui-monospace,monospace;letter-spacing:-.4px;line-height:1}
.aot-sw.busy .pct{display:flex}
/* 活跃指示：有内存占用、未被限制/归档、且还有非缓存进程 */
/* 绿点绝对定位到文字列左边的空隙里（li 的 gap=14px），
   完全不参与文本流 —— 用 0.72em 锚在首行中线，副行自动换行时仍稳稳对齐第一行 */
.dot-live{position:absolute;left:-11px;top:0.72em;margin-top:-3px;
width:6px;height:6px;border-radius:50%;background:#12b76a;
box-shadow:0 0 0 2px rgba(18,183,106,.16);
animation:dotPulse 2.2s ease-in-out infinite}
@keyframes dotPulse{0%,100%{opacity:.35;transform:scale(.78)}50%{opacity:1;transform:scale(1)}}
@media (prefers-reduced-motion:reduce){.dot-live{animation:none}}
/* 单应用清理：只清后台进程（am kill），不动自启动 */
.kill-x{flex:none;width:19px;height:19px;line-height:17px;text-align:center;border-radius:50%;
font-size:14px;color:var(--ink3);border:1px solid var(--track);cursor:pointer;
user-select:none;-webkit-tap-highlight-color:transparent;transition:background .12s,color .12s}
.kill-x:active{background:var(--track);color:var(--ink)}
/* 设置页外链：跳到浏览器打开，不在 WebView 里替换界面 */
.ext{color:#0f6e56;text-decoration:none;padding:6px 2px;border-radius:6px}
.ext:active{background:var(--track)}
.ext-sep{color:var(--ink3);font-size:12px}
.ext-note{font-size:11.5px;color:var(--ink3);line-height:1.55;padding:0 0 6px}
/* 版本号：构建时由 gen_assets.py 把 __APP_VERSION__ 换成 manifest 里的 versionName */
.refresh{transform-origin:50% 50%;will-change:transform}
/* 用对称 SVG 代替 ↻ 字符：字符的字形墨迹不在 em 框正中，绕中心旋转会看出偏心摇晃 */
.refresh svg{display:block}
.refresh.spinning{color:#0f6e56}
.aot-lb{flex:none;font-size:11px;color:var(--ink3);font-family:ui-monospace,monospace;
min-width:22px;text-align:right}
.rt-top{flex:none;display:flex;align-items:center;gap:7px}
.tag.sys{flex:none;background:var(--bluebg);color:var(--blue);font-size:10px;
padding:1px 6px;border-radius:5px;line-height:1.6;font-weight:400}
.tag.sf{flex:none;font-size:10px;padding:1px 6px;border-radius:5px;line-height:1.6;font-weight:500;cursor:pointer}
.tag.sf:active{opacity:.65}
.tag.sf-u{background:var(--redbg);color:var(--red);border:0.5px solid #eec2c2}
.tag.sf-e{background:#fdf3d7;color:#8f5b00;border:0.5px solid #ecd49a}
.tag.sf-a{background:var(--bluebg);color:var(--blue);border:0.5px solid #bdd9f2}
.tag.sf-r{background:var(--greenbg);color:#0f6e56;border:0.5px solid #b8dfcb}
html.dark .tag.sf-u{background:#4a2222;color:#f5a5a5;border-color:#6b3030}
html.dark .tag.sf-e{background:#3a2a12;color:#fac775;border-color:#5b421c}
html.dark .tag.sf-a{background:#17293a;color:#8cc4f8;border-color:#264564}
html.dark .tag.sf-r{background:#19362b;color:#6ee7b7;border-color:#265443}
.sf-hd{display:flex;align-items:flex-start;justify-content:space-between;gap:8px;margin-bottom:8px}
.sf-hd-l{display:flex;align-items:center;gap:6px;flex:1;min-width:0;flex-wrap:wrap}
.sf-ref{flex:none;margin-left:auto;font-size:12px;font-weight:700;color:#b45309;white-space:nowrap;padding-top:2px}
html.dark .sf-ref{color:#fbbf24}
.sf-pkg{display:flex;flex-wrap:wrap;align-items:baseline;gap:2px 8px;font-size:12px;color:var(--ink3);font-family:ui-monospace,monospace;margin-bottom:8px}
.sf-pkg-id{overflow-wrap:anywhere;word-break:break-all}
.sf-pkg-lv{white-space:nowrap;font-family:inherit}
.sf-desc{font-size:13.5px;color:var(--ink);line-height:1.6;margin-bottom:10px;overflow-wrap:anywhere;word-break:break-word}
.sf-adv{font-size:12.5px;line-height:1.55;padding:8px 10px;border-radius:9px;background:var(--bg);color:var(--ink2);margin-bottom:8px;overflow-wrap:anywhere;word-break:break-word}
.sf-adv.u{background:var(--redbg);color:var(--red)}
.sf-ex{margin-bottom:10px;padding:9px 11px;border-radius:10px;background:#eef7f3;border:0.5px solid #b8dfcb}
html.dark .sf-ex{background:#132620;border-color:#265443}
.sf-ex-hd{display:flex;align-items:center;gap:6px;flex-wrap:wrap;margin-bottom:5px}
.sf-ex-pill{display:inline-flex;align-items:center;font-size:10.5px;font-weight:600;letter-spacing:.2px;
padding:1.5px 7px;border-radius:5px;background:#0f6e56;color:#fff;line-height:1.55}
html.dark .sf-ex-pill{background:#196f58;color:#e6fff6}
.sf-ex-rom{margin-left:auto;font-size:10.5px;color:var(--ink3);font-family:ui-monospace,monospace}
.sf-ex-desc{font-size:13px;color:var(--ink);line-height:1.58;overflow-wrap:anywhere;word-break:break-word}
.safe-stat{flex:1;min-width:0;display:flex;flex-direction:column;gap:2px;line-height:1.35}
.safe-stat-main{font-size:12.5px;font-weight:500;color:var(--ink)}
.safe-stat-sub{font-size:11.5px;color:var(--ink3)}
.safe-ex-hi{color:#0f6e56;font-weight:600}
html.dark .safe-ex-hi{color:#6ee7b7}
.sf-src{font-size:11.5px;line-height:1.55;color:var(--ink3);overflow-wrap:anywhere;word-break:break-word}
.fb-lv{display:flex;gap:6px;margin:8px 0 10px}
.fb-lv button{flex:1;min-height:30px;padding:0 4px;font-size:12.5px;border-radius:8px;
background:var(--bg);color:var(--ink2);border:0.5px solid var(--line)}
.fb-lv button.on{background:#0f6e56;color:#fff;border-color:#0f6e56}
.fb-ta{width:100%;min-height:94px;padding:10px 12px;border-radius:10px;border:0.5px solid var(--line);
background:var(--bg);color:var(--ink);font-size:14px;line-height:1.55;font-family:inherit;
resize:none;outline:none;box-sizing:border-box}
.fb-ta:focus{border-color:#0f6e56}
.fb-ta::placeholder{color:var(--ink3)}
.fb-note{font-size:11.5px;line-height:1.5;color:var(--ink3);margin-top:8px}
.rules-tabs{display:inline-flex;align-items:center;padding:2px;border-radius:10px;
background:var(--card);border:0.5px solid var(--line);gap:2px;flex:none;margin-left:8px}
.rules-tabs .rtab{border:0;background:transparent;color:var(--ink2);font-size:13px;font-weight:500;
padding:0 11px;min-height:26px;height:26px;border-radius:8px;white-space:nowrap}
.rules-tabs .rtab.on{background:#0f6e56;color:#fff}
.rule-card{margin:10px 16px 0;padding:11px 12px;border-radius:12px;background:var(--card);border:0.5px solid var(--line)}
.rule-top{display:flex;align-items:center;gap:8px}
.rule-auto{display:flex;flex-wrap:wrap;align-items:center;justify-content:space-between;gap:8px 12px;margin-top:9px;padding-top:9px;border-top:0.5px solid var(--line);font-size:12.5px;color:var(--ink2)}
.rule-auto-item{display:inline-flex;align-items:center;gap:6px;white-space:nowrap}
#rules>.sheet-hd{flex-wrap:wrap;gap:9px 0}
#rulesTabs{order:3;width:100%;margin:0}
#rulesTabs .rtab{flex:1;padding:0 3px;font-size:13px;height:32px}
#optScroll{overflow-y:auto;flex:1;min-height:0;padding:14px 16px 32px}
.opt-box{border:0.5px solid var(--line);background:var(--card);border-radius:14px;padding:14px}
.opt-line,.opt-report,.opt-row,#optFoot,.opt-stats{display:flex;align-items:center;justify-content:space-between;gap:10px}
.opt-line b,.opt-report b{font-size:15px}
.opt-note,#optLast,.opt-report span,.opt-row small,.opt-why,.opt-empty{font-size:12px;color:var(--ink2);line-height:1.6}
.opt-note{margin:6px 0 0}
#optOffline{color:var(--green);font-weight:600}
#optScan{width:100%;margin-top:13px;min-height:40px}
.opt-report{margin:18px 0 10px;flex-wrap:wrap}
.opt-report span,#optLast{font-size:11px}
.opt-stats{gap:4px;background:var(--card);padding:12px 4px;border-radius:12px;border:0.5px solid var(--line)}
.opt-stats div{flex:1;text-align:center}
.opt-stats strong,.opt-stats small,.opt-row small,.opt-why{display:block}
.opt-stats strong{font-size:19px;line-height:1.4}
.opt-stats div:nth-child(2) strong,.opt-stats div:nth-child(3) strong{color:var(--green)}
.opt-stats small{font-size:11.5px;color:var(--ink2)}
.opt-empty{padding:24px 10px;text-align:center}
#optRows h3,#optRows summary{font-size:14px;font-weight:600;margin:18px 0 3px;cursor:pointer}
.opt-row{border-bottom:.5px solid var(--line);padding:10px 0}
.opt-row label{flex:1;min-width:0;display:flex;align-items:center;gap:10px}
.opt-row input{width:19px;height:19px;min-height:0;flex:none;accent-color:#0f6e56}
.opt-row label>span{min-width:0;overflow-wrap:anywhere}
.opt-row b{font-size:14px;font-weight:550}
.opt-row small{font-family:monospace;color:var(--ink3)}
.opt-row .opt-link{min-height:34px;font-size:12px;padding:0 7px;background:transparent;border:0;color:var(--blue);flex:none}
#optFoot{flex:none;padding:10px 16px calc(12px + env(safe-area-inset-bottom));border-top:.5px solid var(--line);background:var(--card)}
#optFoot button{flex:1;padding:0 4px;min-width:0;min-height:43px;font-size:14px}
.rule-pane{flex:1;min-height:0;display:flex;flex-direction:column}
.rule-row{padding:11px 16px;border-bottom:0.5px solid var(--line);background:var(--card);cursor:pointer}
.rule-row:active{background:var(--bg)}
.rule-hd{display:flex;align-items:center;gap:6px;min-width:0}
.rule-pkg{flex:1;min-width:0;font-size:13px;font-weight:500;font-family:ui-monospace,monospace;color:var(--ink);overflow:hidden;text-overflow:ellipsis;white-space:nowrap}
.rule-src{flex:none;font-size:10px;padding:1px 6px;border-radius:5px;background:var(--bg);color:var(--ink3)}
.rule-desc{font-size:12px;color:var(--ink2);line-height:1.5;margin-top:4px;display:-webkit-box;-webkit-line-clamp:2;-webkit-box-orient:vertical;overflow:hidden;overflow-wrap:anywhere;word-break:break-word}
.rule-bar .seg{font-size:13px;padding:0 2px;white-space:nowrap}
.rule-sum{margin:6px 16px 0;font-size:11.5px;color:var(--ink3);font-family:ui-monospace,monospace}
.rule-more{padding:14px 16px;text-align:center;font-size:12px;color:var(--ink3)}
.perm-chips{display:flex;gap:6px;margin:8px 16px 0;overflow-x:auto;padding-bottom:2px;-webkit-overflow-scrolling:touch}
.perm-chips::-webkit-scrollbar{display:none}
.perm-chips .pchip{flex:none;background:var(--card);border:0.5px solid var(--line);border-radius:8px;
padding:0 10px;font-size:12.5px;font-weight:500;color:var(--ink2);min-height:28px;white-space:nowrap}
.perm-chips .pchip.on{background:#0f6e56;color:#fff;border-color:#0f6e56}
.perm-tags{display:flex;flex-wrap:wrap;gap:5px;margin-top:6px}
.perm-tag{font-size:11px;padding:2px 7px;border-radius:6px;background:var(--bg);color:var(--ink2)}
.perm-tag.deny{background:var(--redbg);color:var(--red)}
.perm-tag.warn{background:#fdf3d7;color:#8f5b00}
.perm-tag.allow{background:var(--greenbg);color:#0f6e56}
.perm-tag.fg{background:var(--bluebg);color:var(--blue)}
.perm-ago{flex:none;margin-left:auto;font-size:11.5px;color:var(--ink3);font-family:ui-monospace,monospace;white-space:nowrap}
.perm-sum-row{display:flex;align-items:center;justify-content:space-between;gap:8px;margin:6px 16px 0}
.perm-sum-row .rule-sum{margin:0;flex:1;min-width:0;overflow:hidden;text-overflow:ellipsis;white-space:nowrap}
.perm-ref{flex:none;background:none;border:0;padding:2px 4px;min-height:0;font-size:12px;color:var(--blue);font-weight:500}
html.dark .perm-tag.deny{background:#4a2222;color:#f5a5a5}
html.dark .perm-tag.warn{background:#3a2a12;color:#fac775}
html.dark .perm-tag.allow{background:#19362b;color:#6ee7b7}
html.dark .perm-tag.fg{background:#17293a;color:#8cc4f8}
.pwr-box{display:flex;align-items:center;justify-content:space-between;gap:10px;padding:10px 12px;
border-radius:11px;background:var(--bg);border:0.5px solid var(--line);margin:8px 0 10px}
.pwr-val{font-size:19px;font-weight:700;font-family:ui-monospace,monospace;color:var(--ink)}
.cell-cal{margin:12px 0;color:var(--ink);font-size:13px}
.cell-cal summary{cursor:pointer;padding:7px 0;color:var(--ink)}
.cell-cal label{display:flex;justify-content:space-between;align-items:center;gap:6px;margin:8px 0}
.cell-cal select{font:inherit;max-width:55%;padding:6px;border:1px solid var(--line);border-radius:8px;background:var(--card);color:var(--ink)}
.cell-cal button{width:100%;margin-top:8px}
.pwr-val.chg{color:#0f6e56}
.pwr-val.dis{color:var(--red)}
.pwr-sub{font-size:11.5px;color:var(--ink3);font-family:ui-monospace,monospace;margin-top:2px}
.pwr-acts{display:flex;gap:8px;margin:10px 0 4px}
.pwr-acts button{flex:1;min-height:38px;padding:6px 10px;font-size:13px;border-radius:10px}
.pwr-row{display:flex;align-items:center;gap:10px;padding:11px 2px;border-bottom:0.5px solid var(--line);cursor:pointer}
.pwr-row:active{opacity:.65}
.pwr-l{flex:1;min-width:0}
.pwr-nm{font-size:14.5px;font-weight:500;color:var(--ink);display:flex;align-items:center;gap:6px;min-width:0}
.pwr-nm span.t{overflow:hidden;text-overflow:ellipsis;white-space:nowrap}
.pwr-dt{font-size:11.5px;color:var(--ink3);font-family:ui-monospace,monospace;margin-top:2px;overflow:hidden;text-overflow:ellipsis;white-space:nowrap}
.pwr-r{flex:none;text-align:right;font-family:ui-monospace,monospace}
.pwr-mah{font-size:14px;font-weight:600;color:var(--ink)}
.pwr-pct{font-size:11px;color:var(--ink3)}
.op-sec{font-size:12px;font-weight:600;color:var(--ink2);margin:12px 0 6px}
.op-row{display:flex;align-items:center;gap:10px;padding:9px 2px;border-bottom:0.5px solid var(--line)}
.op-l{flex:1;min-width:0}
.op-nm{font-size:14px;color:var(--ink);font-weight:500}
.op-tm{font-size:11.5px;color:var(--ink3);margin-top:2px}
.op-badge{flex:none;font-size:11px;padding:2px 8px;border-radius:10px;background:var(--bg);color:var(--ink3)}
.op-badge.allow{background:var(--greenbg);color:#0f6e56}
.op-badge.deny{background:var(--redbg);color:var(--red)}
.op-badge.fg{background:var(--bluebg);color:var(--blue)}
html.dark .op-badge.allow{background:#19362b;color:#6ee7b7}
html.dark .op-badge.deny{background:#4a2222;color:#f5a5a5}
footer{position:relative;flex:none;z-index:20;background:var(--card);
border-top:0.5px solid var(--line);padding:12px 18px calc(12px + env(safe-area-inset-bottom));
display:flex;flex-direction:column}
#list{flex:1;min-height:0;overflow-y:auto;-webkit-overflow-scrolling:touch;overscroll-behavior:contain}
#empty{flex:none}
#info{display:flex;align-items:center;gap:8px;font-size:13px;color:var(--ink2);line-height:1.4}
#info .i-sel{flex:none}
#info .i-mem{margin-left:auto;flex:none;color:var(--ink3);text-align:right}
#info .i-mem b{color:var(--ink2)}
#restrictionNote{font-size:13px;line-height:1.45;color:var(--ink2);margin-top:5px}
.btns #btnRestrict[data-settings]{font-size:14px;padding:0 2px}
#battery{flex:1;font-size:11.5px;color:var(--ink3);line-height:1.4}
.btns{display:flex;gap:8px;margin-top:10px;max-height:60px;opacity:1;
transform:translateY(0);overflow:hidden;
transition:max-height .24s cubic-bezier(.22,.8,.28,1),opacity .2s ease,transform .24s cubic-bezier(.22,.8,.28,1),margin-top .24s cubic-bezier(.22,.8,.28,1)}
body.no-info:not(.has-sel) .btns{max-height:0;opacity:0;margin-top:0;
transform:translateY(16px);pointer-events:none}
.btns button{flex:1;padding:0 6px;font-size:16px;min-height:36px}
#info b{color:var(--ink);font-weight:600}
#clearSel{color:#185fa5;margin-left:8px;font-size:12px;text-decoration:underline}
.mfoot{flex:none;display:flex;align-items:center;gap:10px;background:var(--card);
border-top:0.5px solid var(--line);padding:10px 18px calc(10px + env(safe-area-inset-bottom))}
#milletSel{flex:none;font-size:13px;color:var(--ink2);line-height:1.4}
#milletSel b{color:var(--ink);font-weight:600}
#milletMem{margin-left:auto;flex:none;font-size:13px;color:var(--ink3);
line-height:1.4;text-align:right}
#milletMem b{color:var(--ink2);font-weight:600}
.mclear{flex:none;min-height:34px;padding:0 14px;font-size:14px;font-weight:500;
border-radius:10px;background:var(--bg);color:var(--ink);border:0.5px solid var(--line)}
button{border:0;border-radius:12px;padding:14px 20px;font-size:16px;font-weight:500;min-height:52px;
font-family:inherit;cursor:pointer;white-space:nowrap}
button:disabled{opacity:.45}
.primary{background:#0f6e56;color:#fff}
.ghost{background:var(--bg);color:var(--ink);border:0.5px solid var(--line)}
/* z-index 必须高于设置页(sheet=50)和弹窗(modal=90)：
   以前是 40，在设置页里点「开始」时提示条被整页盖住，一条都看不见 */
#toast{position:fixed;left:50%;bottom:116px;transform:translateX(-50%) translateY(10px);
/* 跟随主题：浅色主题用浅底深字，深色主题用深底浅字。
   以前写死 #2c2c2a 黑底，浅色主题下很突兀，也和系统 Toast 不一致 */
background:var(--card);color:var(--ink);border:0.5px solid var(--line);
box-shadow:0 6px 24px rgba(0,0,0,.14);
padding:12px 18px;border-radius:16px;font-size:14px;opacity:0;
transition:opacity .2s,transform .2s;pointer-events:none;z-index:95;
width:70vw;max-width:70vw;box-sizing:border-box;text-align:center}
html.dark #toast{box-shadow:0 6px 24px rgba(0,0,0,.5)}
#toast.show{opacity:1;transform:translateX(-50%) translateY(0)}
/* 长文案（失败原因这类）：单行居中读不动，而且窄框会把它顶成一条竖长条 */
#toast.long{width:88vw;max-width:88vw;text-align:left;
line-height:1.55;font-size:13.5px}
/* 索引引导条：没有索引 / 索引没建完时挂在列表上方，点一下进设置页去构建 */
.idxhint{flex:none;margin:8px 16px 2px;padding:10px 12px;border-radius:11px;
background:var(--bluebg);color:var(--ink);border:0.5px solid var(--line);
font-size:13px;line-height:1.5;cursor:pointer}
.idxhint:active{opacity:.7}
.idxhint b{font-weight:600;color:var(--blue)}
/* 「不再提示」：蓝字、与正文同基线、右对齐，不抢主文案的注意力 */
.idxhint .hint-off{display:inline-block;margin-left:8px;color:var(--blue);
text-decoration:underline;font-size:12px;white-space:nowrap}
.empty{padding:60px 20px;text-align:center;color:var(--ink3);font-size:16px}
.sortbar{display:flex;gap:8px;margin-top:8px}
.sec{font-size:13px;color:var(--ink2);font-weight:500;margin:16px 0 5px}
/* 设置页：标签放左边、按钮放右边，一行搞定，比「标题一行 + 按钮一行」省一半竖向空间 */
.setrow{display:flex;align-items:center;gap:36px;margin:17px 0}
.setrow-lb{flex:none;width:84px;font-size:13px;color:var(--ink2);font-weight:500;line-height:1.3;white-space:nowrap;display:flex;align-items:center;gap:1px}
.setrow .sortbar{flex:1;margin-top:0;gap:10px}
.setrow-unit{flex:none;font-size:12px;color:var(--ink3)}
.upd-auto{flex:1;min-width:0;margin-left:8px;text-align:right;font-size:12px;color:var(--ink2);overflow:hidden;text-overflow:ellipsis;white-space:nowrap}
/* 版本号与开源/打赏链接同行：左边版本、右边链接 */
.ver-row{display:flex;align-items:center;gap:10px;margin-top:14px;font-size:12px;color:var(--ink3)}
.ver-links{margin-left:auto;flex:none;display:flex;align-items:center;gap:6px}
.ver-links .ext{font-size:11.5px;padding:2px 0}
.info-note a{color:#0f6e56;text-decoration:none}
/* 更新按钮兼作进度条：用背景渐变填充，不改 DOM 结构 */
.edit.prog{background-image:linear-gradient(to right,#cfe8dc var(--p,0%),transparent var(--p,0%));
  transition:background-image .2s linear}
#appTitle{cursor:pointer;display:flex;align-items:center;gap:5px;min-width:0}
#appNameTx{overflow:hidden;text-overflow:ellipsis;white-space:nowrap}
/* 三处 ⓘ 提示统一用同一个字符字形，保证视觉大小完全一致（11.5px = 电池行/性能模式行字号） */
.idx-note{font-size:11.5px;color:var(--ink3);line-height:1.55;margin-top:5px}
.choice-btns{display:flex;flex-direction:column;gap:8px;padding:0 4px 4px}
.choice-btn{width:100%;padding:11px 12px;border-radius:10px;border:0.5px solid var(--line);background:var(--card);color:var(--ink);font-size:14px;cursor:pointer}
.choice-btn.primary{background:#0f6e56;border-color:#0f6e56;color:#fff}
.choice-btn:active{opacity:.85}
@keyframes pulseBtn{0%,100%{transform:scale(1);box-shadow:0 0 0 0 rgba(15,110,86,.45)}50%{transform:scale(1.14);box-shadow:0 0 0 9px rgba(15,110,86,0)}}
.pulse{animation:pulseBtn 1s ease-in-out 4}
.loc-btn,.share-apk-btn{flex:none;margin-left:6px;display:inline-flex;align-items:center;justify-content:center;width:26px;height:26px;padding:0;border-radius:50%;background:var(--card);border:0.5px solid var(--line);color:var(--ink2);cursor:pointer;-webkit-tap-highlight-color:transparent}
.loc-btn:active,.share-apk-btn:active{background:var(--bg)}
.share-apk-btn.busy{opacity:.55}
.loc-btn svg,.share-apk-btn svg{width:14px;height:14px;fill:none;stroke:currentColor;stroke-width:1.8;stroke-linecap:round;stroke-linejoin:round}
/* 操作记录页：归档与限制列表备份卡片 */
.bk-hd{display:flex;align-items:baseline;justify-content:space-between;gap:8px}
.bk-cnt{font-size:11.5px;color:var(--ink3);font-family:ui-monospace,monospace;flex:none}
.bk-dir{display:flex;align-items:center;gap:6px;margin-top:8px;padding:7px 9px;border-radius:8px;
background:var(--bg);border:0.5px solid var(--line);font-size:11.5px;color:var(--ink2)}
.bk-dir-lb{flex:none;color:var(--ink3)}
.bk-dir-v{flex:1;min-width:0;overflow:hidden;text-overflow:ellipsis;white-space:nowrap;
font-family:ui-monospace,monospace;color:var(--ink)}
.bk-link{flex:none;padding:2px 4px;background:none;border:0;color:#0f6e56;font-size:12px;font-weight:600;cursor:pointer}
html.dark .bk-link{color:#6ee7b7}
.bk-link:active{opacity:.65}
.bk-acts{display:flex;gap:8px;margin-top:10px}
.bk-btn{flex:1;min-height:35px;padding:6px 8px;border-radius:9px;font-size:13px;font-weight:600;
background:var(--bg);color:var(--ink);border:0.5px solid var(--line);cursor:pointer;white-space:nowrap}
.bk-btn.primary{background:#0f6e56;color:#fff;border-color:#0f6e56}
.bk-btn:active{opacity:.82}
.bk-btn:disabled{opacity:.5}
.i-dot{flex:none;font-style:normal;font-size:11.5px;line-height:1;color:var(--ink3);
transition:color .12s}
#appTitle:active .i-dot{color:var(--ink2)}
.tip-i{font-style:normal}
body.no-info .tip-i{display:none}
/* 白名单 / 规则与权限面板标题上的 ⓘ 是展开说明与更新区的唯一入口，不能跟着界面提示一起隐藏 */
body.no-info #milletInfo,body.no-info #rulesInfo{display:inline-flex}
#rules #rulesInfo[hidden]{display:none!important}
/* 设置页的图标选择器 */
.icon-grid{display:grid;grid-template-columns:repeat(3,1fr);gap:7px;margin-top:6px}
.icon-cell{position:relative;display:flex;flex-direction:column;align-items:center;gap:3px;
padding:6px 4px 5px;border-radius:10px;background:var(--card);border:1.5px solid var(--line)}
.icon-cell img{width:42px;height:42px;border-radius:10px;display:block;
box-shadow:0 0 0 0.5px rgba(0,0,0,.12)}
.icon-cell span{font-size:11px;color:var(--ink3);line-height:1}
.icon-cell.on{border-color:#0f6e56}
.icon-cell.on span{color:#0f6e56;font-weight:600}
/* 分段按钮与 .edit 完全对齐：同字号(15px)、同高(28px)、同字重(500)。
   🔴 字重以前是 400、选中态 500，而「开始/检查」那类 .edit 继承全局 button 的 500，
   于是同一屏里有的粗有的细，同一行里选中和未选中也不一样粗。现在统一 500。 */
.seg{flex:1;background:var(--card);border:0.5px solid var(--line);border-radius:8px;
padding:0;font-size:15px;color:var(--ink2);min-height:28px;font-weight:500}
.seg.on{background:#0f6e56;color:#fff;border-color:#0f6e56}
.tag.w{background:#faeeda;color:#854f0b}
/* 白名单：排在「已限制」上方，单独一个胶囊 */
.tag.b{background:#e3f0eb;color:#0f6e56}
.modal{position:fixed;top:0;right:0;bottom:0;left:0;background:rgba(0,0,0,.45);display:none;
align-items:center;justify-content:center;padding:24px;z-index:60}
.modal.show{display:flex}
.modal-box{background:var(--card);border-radius:16px;padding:22px 20px 18px;
width:100%;max-width:340px;max-height:84vh;display:flex;flex-direction:column;overflow:hidden;box-shadow:0 8px 32px rgba(0,0,0,.18)}
#modal-msg{font-size:16px;line-height:1.6;margin:0 0 20px;white-space:pre-wrap;color:var(--ink);
overflow-y:auto;overflow-wrap:anywhere;word-break:break-word;min-height:0}
.modal-opt{display:none;align-items:center;gap:7px;margin:-2px 0 14px;font-size:12px;
color:var(--ink3);cursor:pointer;user-select:none}
.modal-opt input{width:15px;height:15px;accent-color:#0f6e56;margin:0}
.modal-btns{display:flex;gap:10px}
/* 启动风险提示：比普通弹窗更高一层，且不允许点遮罩关闭 */
.risk{position:fixed;top:0;right:0;bottom:0;left:0;background:rgba(0,0,0,.5);display:none;
align-items:center;justify-content:center;padding:22px;z-index:90}
.risk.show{display:flex}
.risk-box{background:var(--card);border-radius:16px;padding:22px 20px 18px;
width:100%;max-width:340px;box-shadow:0 8px 32px rgba(0,0,0,.22)}
.risk-box h3{font-size:16px;margin:0 0 10px;color:var(--ink)}
.risk-box p{font-size:13.5px;line-height:1.65;color:var(--ink2);margin:0 0 10px}
.risk-link{display:inline-block;font-size:13px;color:#0f6e56;text-decoration:none;
padding:2px 0 10px}
.risk-foot{font-size:12px;color:var(--ink3);line-height:1.6;margin:2px 0 16px;
padding-top:10px;border-top:0.5px solid var(--line)}
.risk-btns{display:flex;gap:10px}
.risk-btns button{flex:1}
.modal-btns button{flex:1}

.br-box{border-bottom:0.5px solid var(--line)}
.br-head,.br-actions{display:flex;align-items:center;justify-content:space-between;gap:12px}
.br-toggle{flex:1;min-width:0;display:flex;align-items:center;gap:10px;justify-content:space-between;text-align:left;padding:13px 0;color:var(--ink);background:transparent;font-weight:400;white-space:normal;font-size:15px}
.br-toggle:after{content:'';flex:none;width:6px;height:6px;border:solid var(--ink3);border-width:0 1.5px 1.5px 0;transform:rotate(-45deg);margin-right:4px}
.br-toggle[aria-expanded=true]:after{transform:rotate(45deg)}
.br-state{display:block;color:var(--ink3);font-size:11.5px;margin-top:3px}
#brDetails{padding:0 0 12px}
#brDetails[hidden]{display:none}
.br-grid{display:grid;grid-template-columns:1fr 1fr;gap:6px}
.br-cell{border:1px solid var(--line);border-radius:9px;padding:8px 10px;display:flex;flex-direction:column;gap:3px;font-size:12px;color:var(--ink2)}
.br-cell{min-width:0;justify-content:center;overflow-wrap:anywhere}
.br-cell.br-missing{display:grid;grid-template-columns:minmax(0,1fr) auto;grid-template-rows:auto auto;align-items:center;column-gap:4px;padding-right:6px}
.br-cell.br-missing>span,.br-cell.br-missing>strong{grid-column:1}
.br-cell .br-setup{grid-area:1/2/3/3;min-height:40px;border-radius:8px;background:var(--greenbg);color:var(--green);font-size:12px;font-weight:600;padding:0 8px;min-width:42px}
html.dark .br-cell .br-setup{background:#183c32;color:#90e2c2}
html.dark .br-cell .br-good{color:#a3cf7d}
html.dark .br-cell .br-wait{color:#f2bb62}
.br-cell .br-setup:active{opacity:.65}
@media(max-width:355px){.br-grid{grid-template-columns:1fr}.br-cell .br-setup{min-height:40px}}
.br-good{color:var(--green)}.br-wait{color:#b57822}
.br-note,#brResult,.br-edition{color:var(--ink2);font-size:12px;line-height:1.55;margin:8px 0}
.br-edition{margin-top:0}.br-actions{flex-wrap:wrap;gap:6px}.br-actions .edit{white-space:nowrap;font-size:12px;padding:0 9px}
#brResult:empty{display:none}
</style>
</head>
<body>
<header>
  <div class="hd"><h1 id="appTitle"><span id="appNameTx">Mine App</span><i class="i-dot tip-i" aria-hidden="true">ⓘ</i></h1>
    <span class="sw-group">
      <svg class="bolt" viewBox="0 0 10 14" aria-hidden="true"><path d="M6 0 L0 8 H4 L3 14 L10 5.5 H6 Z"/></svg>
      <label id="perfSwitch" class="switch" style="display:none"><input type="checkbox" id="perfChk" disabled><span class="slider"></span></label>
    </span>
    <span class="sw-text" id="btnTune" aria-label="tuning">性能模式 <i class="tip-i">ⓘ</i></span>
    <button class="refresh" id="btnRefresh" aria-label="刷新"><svg viewBox="0 0 24 24" width="18" height="18" aria-hidden="true"><path fill="none" stroke="currentColor" stroke-width="2.2" stroke-linecap="round" d="M20 12a8 8 0 1 1-8-8"/><path fill="currentColor" d="M15.6 4 11.2 1.4v5.2z"/></svg></button></div>
  <div class="subline"><span id="battery"></span><span id="stat">加载中…</span></div>
  <div class="banner" id="banner" style="display:none"></div>
  <input id="q" type="search" data-tp="searchPh" placeholder="搜索应用名或包名，点下方按钮切换排序" autocomplete="off">
  <div class="sortbar" id="sortbar">
    <button class="seg on" data-sort="default" data-t="sortDefault">默认</button>
    <button class="seg" data-sort="mem" data-t="sortMem">运存</button>
    <button class="seg" data-sort="idle" data-t="sortIdle">闲置</button>
    <button class="seg" data-sort="power" data-t="sortPower">功率</button>
    <button class="seg" data-sort="cpu" data-t="sortCpu">CPU</button>
    <button class="seg" data-sort="wake" data-t="sortWake">唤醒</button>
  </div>
</header>
<div class="idxhint" id="idxHint" style="display:none"></div>
<ul id="list"></ul>
<div class="empty" id="empty" data-t="empty" style="display:none">没有匹配的应用</div>
<footer>
  <div id="info"></div>
  <div id="restrictionNote" role="status" hidden></div>
  <div class="btns">
    <button class="ghost" id="btnFreezeSel" data-t="archive">归档</button>
    <button class="ghost" id="btnUnfreeze" data-t="release">还原</button>
    <button class="ghost" id="btnRestrict" data-t="restrict">限制</button>
    <button class="ghost" id="btnUnrestrict" data-t="unrestrict">解限</button>
  </div>
</footer>
<div id="alert" class="sheet">
  <div class="sheet-hd"><h2 id="alertTitle">提示</h2>
    <button class="close" id="alertClose">×</button></div>
  <div class="sheet-body" id="alertBody"></div>
</div>
<div id="tune" class="sheet">
  <div class="sheet-hd"><h2 data-t="tuneTitle">性能调优</h2><button class="close" id="tuneClose">×</button></div>
  <div class="sheet-body" id="tuneBody"></div>
</div>
<div id="millet" class="sheet">
  <div class="sheet-hd"><h2><span data-t="milletTitle">Millet 白名单</span><i class="i-dot tip-i" id="milletInfo" role="button" aria-label="info">ⓘ</i></h2>
    <button class="hd-save" id="milletSave" data-t="save">保存</button>
    <button class="close" id="milletClose">×</button></div>
  <div class="millet-note" id="milletNote" style="display:none" data-t="milletNote">把应用加进系统的 doze / standby 白名单（MILLET_NO_RESTRICT_APP），系统不再按「长时间未使用」压制它的后台活动。注意：这不改变 MIUI 界面里的「省电策略」—— 那个开关是 powerkeeper 自己维护的另一套状态，需要到应用信息页单独设成「无限制」。</div>
  <div class="msearch"><input type="search" id="mq" data-tp="searchPh" placeholder="搜索应用名或包名"></div>
  <div class="sortbar" id="milletSort" style="margin:8px 16px 0">
    <button class="seg on" data-msort="default" data-t="sortDefault">默认</button>
    <button class="seg" data-msort="mem" data-t="sortMem">运存</button>
    <button class="seg" data-msort="idle" data-t="sortIdle">闲置</button>
    <button class="seg" data-msort="power" data-t="sortPower">功率</button>
    <button class="seg" data-msort="cpu" data-t="sortCpu">CPU</button>
    <button class="seg" data-msort="wake" data-t="sortWake">唤醒</button>
    <button class="seg" data-msort="picked" data-t="picked">已选</button>
  </div>
  <ul id="milletList" style="flex:1;overflow-y:auto;margin:8px 0 0"></ul>
  <div class="mfoot">
    <span id="milletSel"></span>
    <button class="mclear" id="milletClear" data-t="clearSel">清空</button>
    <span id="milletMem"></span>
  </div>
</div>
<div id="settings" class="sheet">
  <div class="sheet-hd"><h2 data-t="settings">设置</h2>
    <button class="close" id="setRules" aria-label="rules" style="margin-left:auto;padding:0;display:flex;align-items:center;justify-content:center">
      <svg viewBox="0 0 24 24" width="17" height="17" fill="none" stroke="currentColor" stroke-width="2" stroke-linecap="round" stroke-linejoin="round" aria-hidden="true"><path d="M9 6h11M9 12h11M9 18h11M4 6h.01M4 12h.01M4 18h.01"/></svg>
    </button>
    <button class="close" id="setRelay" aria-label="relay" style="margin-left:16px;padding:0;display:flex;align-items:center;justify-content:center">
      <svg viewBox="0 0 24 24" width="22" height="22" fill="none" stroke="currentColor" stroke-linecap="round" stroke-linejoin="round" aria-hidden="true"><path stroke-width="1.8" d="M12 2.4l7.4 2.8v5.5c0 4.4-3.1 8.3-7.4 9.5-4.3-1.2-7.4-5.1-7.4-9.5V5.2L12 2.4z"/><g stroke-width="1.15"><path d="M14.1 9.9H9.9"/><path d="M10.45 9.45L9.9 9.9l0.55 0.45"/><path d="M9.9 13.7h4.2"/><path d="M13.55 13.25l0.55 0.45-0.55 0.45"/></g></svg>
    </button>
    <button class="close" id="setHistory" aria-label="history" style="margin-left:16px;padding:0;display:flex;align-items:center;justify-content:center">
      <svg viewBox="0 0 24 24" width="17" height="17" fill="none" stroke="currentColor" stroke-width="2" stroke-linecap="round" stroke-linejoin="round" aria-hidden="true"><circle cx="12" cy="12" r="9"/><path d="M12 7v5l3.5 2"/></svg>
    </button>
    <button class="close" id="setClose" style="margin-left:16px">×</button></div>
  <div class="sheet-body">
    <div class="setrow">
      <span class="setrow-lb" data-t="secName">应用名称</span>
      <div class="sortbar" id="nameBar">
        <button class="seg" data-name="auto" data-t="nameAuto">自动</button>
        <button class="seg" data-name="zh">中文</button>
        <button class="seg" data-name="en">English</button>
      </div>
    </div>
    <div class="setrow">
      <span class="setrow-lb" data-t="secTheme">主题</span>
      <div class="sortbar" id="themeBar">
        <button class="seg" data-theme="auto" data-t="themeAuto">自动</button>
        <button class="seg" data-theme="light" data-t="themeLight">浅色</button>
        <button class="seg" data-theme="dark" data-t="themeDark">深色</button>
      </div>
    </div>
    <div class="setrow">
      <span class="setrow-lb" data-t="secLang">语言</span>
      <div class="sortbar" id="langBar">
        <button class="seg" data-lang="auto" data-t="langAuto">自动</button>
        <button class="seg" data-lang="zh" data-t="langZh">中文</button>
        <button class="seg" data-lang="en" data-t="langEn">English</button>
      </div>
    </div>
    <div class="sec" id="iconSec">
      <span data-t="secIcon">应用图标</span>
      <a href="#" id="iconToggle" style="color:var(--green);font-size:12px;
         text-decoration:none;cursor:pointer">展开</a>
      <label><span data-t="listPics">展示列表内应用图标</span><span class="switch">
        <input type="checkbox" role="switch" id="listPics"><span class="slider"></span>
      </span></label>
    </div>
    <div class="icon-grid" id="iconGrid"></div>
    <div class="setrow" style="gap:10px">
      <div style="flex:1.12;min-width:0;display:flex;align-items:center;gap:5px">
        <span class="setrow-lb" data-t="battDesign" style="width:auto;flex:none;white-space:nowrap">电池设计容量</span>
        <input id="battDesignIn" type="number" inputmode="numeric" min="1000" max="30000" step="100"
               placeholder="5000"
               style="flex:1;min-width:46px;text-align:right;padding:7px 7px;font-size:13.5px;
                      border:0.5px solid var(--line);border-radius:10px;
                      background:var(--card);color:var(--ink);outline:none;-webkit-appearance:none">
        <span class="setrow-unit">mAh</span>
      </div>
      <div style="flex:1;min-width:0;display:flex;align-items:center;gap:5px">
        <span class="setrow-lb" data-t="shortcutKeep" style="width:auto;flex:none;white-space:nowrap">建标保活</span>
        <input id="shortcutKeepIn" type="number" inputmode="numeric" min="1" max="21600" step="10"
               placeholder="30"
               style="flex:1;min-width:46px;text-align:right;padding:7px 7px;font-size:13.5px;
                      border:0.5px solid var(--line);border-radius:10px;
                      background:var(--card);color:var(--ink);outline:none;-webkit-appearance:none">
        <span class="setrow-unit">s</span>
      </div>
    </div>
    <div class="info-note" style="border-top:0;padding-top:0;margin-top:2px">
      <span data-t="battDesignNote" data-html="1">部分机型无法读取或双电芯读取偏小，建议&nbsp;&nbsp;<a href="#" id="lnkBattSet">查看</a>&nbsp;&nbsp;后手动填写覆盖，留空恢复自动。<br>建标保活时间：退台后默认 30s 自动归档，上限 21600s（6h）。</span>
    </div>
    <div class="setrow" style="margin-bottom:0;gap:0">
      <div style="flex:1;min-width:0;display:flex;align-items:center;gap:6px">
        <span class="setrow-lb" data-t="keepCard" style="width:auto;flex:none;white-space:nowrap">后台卡片</span>
        <label class="switch">
          <input type="checkbox" id="showCardChk"><span class="slider"></span>
        </label>
      </div>
      <div style="flex:1;min-width:0;display:flex;align-items:center;gap:6px">
        <span class="setrow-lb" style="width:auto;flex:none;white-space:nowrap">
          <span data-t="secTip">界面提示</span><i class="i-dot" id="tipHelp" role="button">(ⓘ)</i>
        </span>
        <label class="switch">
          <input type="checkbox" id="tipChk"><span class="slider"></span>
        </label>
      </div>
      <div style="flex:1;min-width:0;display:flex;align-items:center;justify-content:flex-end;gap:6px">
        <span class="setrow-lb" data-t="aotKeep" style="width:auto;flex:none;white-space:nowrap">保持AOT</span>
        <label class="switch">
          <input type="checkbox" id="aotChk"><span class="slider"></span>
        </label>
      </div>
    </div>
    <div class="info-note" style="border-top:0;padding-top:0;margin-top:4px;margin-bottom:12px">
      <span data-t="keepNote" data-html="1">本App实测后台能耗低到测不出，而显示卡片易被误杀，按需开启。建议允许&nbsp;&nbsp;<a href="#" id="lnkNotif">通知</a>&nbsp;&nbsp;和&nbsp;&nbsp;<a href="#" id="lnkAuto">自启动</a>&nbsp;&nbsp;，并将&nbsp;&nbsp;<a href="#" id="lnkPower">电源管理设为无限制</a>&nbsp;&nbsp;，以免被杀。<br>保持AOT：2-5点息屏满电充电，自动补编更新失效应用。</span><span id="aotState" style="font-size:11.5px;color:var(--ink3);margin-left:4px;display:none"></span>
    </div>

    <div class="setrow" style="gap:0;margin:12px 0 0;align-items:center">
      <div style="flex:1;min-width:0;display:flex;align-items:center;padding-right:6px">
        <span class="setrow-lb" data-t="idxTitle" style="width:auto;flex:none;white-space:normal;line-height:1.3">初始化应用查找</span>
      </div>
      <div style="flex:1;min-width:0;display:flex;align-items:center;justify-content:flex-start">
        <button class="edit" id="idxBtn" data-t="idxStart" style="padding:0 14px;flex:none">开始</button>
      </div>
      <div style="flex:1;min-width:0;display:flex;align-items:center;justify-content:flex-end;gap:6px">
        <span class="setrow-lb" data-t="a11yKeep" style="width:auto;flex:none;white-space:nowrap">保持无障碍</span>
        <label class="switch">
          <input type="checkbox" id="a11yKeepChk" checked><span class="slider"></span>
        </label>
      </div>
    </div>
    <div class="idx-note" data-t="idxNote" data-html="1" style="margin:4px 0 0">遍历桌面建立应用位置索引，用于应用查找，可随时打断、续建。推荐无障碍路径，速度更快。</div>


    <div class="setrow" id="chanRow" style="gap:8px;margin:14px 0 0;align-items:center;display:none">
      <div class="setrow-lb" data-t="chanTitle" style="width:auto;flex:none;white-space:nowrap;line-height:1.4">执行通道</div>
      <span id="chanState" style="flex:none;font-size:13px;color:var(--ink3)">—</span>
      <!-- Shizuku 授权状态并到本行右端：已授权绿、未授权灰，未授权时才出现「授权」按钮 -->
      <!-- 右侧状态与动作跟着当前通道走：无线 ADB → 未配对/已配对 + 配对；Shizuku → 未授权/已授权 + 授权 -->
      <span id="szState" style="margin-left:auto;flex:none;font-size:12.5px;color:var(--ink3);white-space:nowrap"></span>
      <button class="edit" id="chanAct" style="padding:0 12px;flex:none;margin-left:6px;display:none">配对</button>
    </div>
    <div id="chanBtns" style="display:none;gap:8px;margin:8px 0 0;flex-wrap:wrap"></div>

    <div class="setrow" style="gap:8px;margin:14px 0 2px">
      <span class="setrow-lb" id="updLabel" data-ver="__APP_VERSION__" style="cursor:pointer;user-select:none;-webkit-user-select:none">v —</span>
      <button class="edit" id="updBtn" data-t="updCheck" style="padding:0 12px">检查</button>
      <span class="upd-auto" data-t="updAuto">每 24 小时自动检查</span>
      <label class="switch"><input type="checkbox" id="updAutoChk"><span class="slider"></span></label>
    </div>
    <div class="ver-row">
      <span id="noticeText" data-t="updPermNote" style="font-size:12px;color:var(--ink2);font-weight:500;line-height:1.5">反馈 QQ 群：106752430</span>
      <span class="ver-links">
        <a class="ext" id="lnkRepo" href="https://github.com/henry-97/MineApp">GitHub GPL-3.0 开源</a>
        <span class="ext-sep">|</span>
        <a class="ext" id="lnkFund" href="https://www.mineapp.download/sponsor.html">打赏</a>
      </span>
    </div>
    <div class="ext-note" style="margin-top:9px" data-t="extLicense">本项目(GPL-3.0)禁止自行闭源分发，如需商务合作，可提 Issue。</div>
  </div>
</div>
<!-- 操作历史：从设置页右上角的时钟按钮打开 -->
<div id="history" class="sheet">
  <div class="sheet-hd">
    <h2 data-t="hisTitle">操作历史</h2>
    <button id="hisClear" data-t="hisClear"
            style="margin-left:12px;padding:0 2px;background:none;border:0;font-size:13.5px;color:var(--ink3)">清空</button>
    <button class="close" id="hisClose" style="margin-left:auto">×</button>
  </div>
  <div class="sheet-body">
    <div class="apk-card" id="hisBackupBox" style="margin:4px 0 12px">
      <div class="bk-hd">
        <div class="apk-title" data-t="bkTitle">归档与限制列表备份</div>
        <span class="bk-cnt" id="bkCount"></span>
      </div>
      <div class="apk-sub" data-t="bkDesc">按首页状态备份归档和限制名单。恢复时，可另选是否对缺少完整记录的应用执行标准限制。</div>
      <div class="bk-dir">
        <span class="bk-dir-lb" data-t="bkDirLb">保存位置</span>
        <span class="bk-dir-v" id="bkDirText">Download/MineApp</span>
        <button class="bk-link" id="bkDirBtn" type="button" data-t="bkDirChange">修改</button>
        <button class="bk-link" id="bkDirReset" type="button" data-t="bkDirReset" style="display:none">默认</button>
      </div>
      <div class="bk-acts">
        <button class="bk-btn primary" id="bkSaveBtn" type="button" data-t="bkSave">备份列表</button>
        <button class="bk-btn" id="bkShareBtn" type="button" data-t="bkShare">分享列表</button>
        <button class="bk-btn" id="bkImportBtn" type="button" data-t="bkImport">读取恢复</button>
      </div>
      <div class="apk-stat" id="bkStat" style="display:none"></div>
    </div>
    <div class="setrow" style="margin-top:0;gap:8px">
      <span class="setrow-lb" data-t="hisLimitLb" style="width:auto;flex:none">保存条数</span>
      <input id="hisLimit" type="text" inputmode="numeric" autocomplete="off" value="200"
             style="width:60px;height:30px;flex:none;padding:0 7px;text-align:right;font-size:14px;border-radius:8px;border:0.5px solid var(--line);background:var(--card);color:var(--ink);-webkit-appearance:none">
      <span data-t="hisLimitNote"
            style="font-size:11.5px;color:var(--ink3);white-space:nowrap">0=不保存，最大值10000</span>
    </div>
    <div id="hisList" style="margin-top:12px"></div>
  </div>
</div>
<div id="relay" class="sheet">
  <div class="sheet-hd">
    <h2 data-t="relayTitle">应用安装与授权</h2>
    <button class="close" id="relayClose" style="margin-left:auto">×</button>
  </div>
  <div class="sheet-body">
    <div class="apk-card" id="apkInstallBox">
      <div class="apk-title" data-t="apkInstTitle">ADB 安装本地安装包</div>
      <div class="apk-sub" data-t="apkInstDesc">选择本机 .apk 或 .apk.1 文件通过 ADB 命令直接安装，可避免部分系统拦截非官方来源应用。</div>
      <button class="apk-btn" id="apkPickBtn" type="button">
        <svg viewBox="0 0 24 24" width="16" height="16" fill="none" stroke="currentColor" stroke-width="2" stroke-linecap="round" stroke-linejoin="round" aria-hidden="true"><path d="M3 7a2 2 0 0 1 2-2h4l2 2h8a2 2 0 0 1 2 2v8a2 2 0 0 1-2 2H5a2 2 0 0 1-2-2V7z"/></svg>
        <span id="apkPickTxt" data-t="apkPickBtn">选择文件（.apk / .apk.1）</span>
      </button>
      <div class="apk-stat" id="apkInstallStat" style="display:none"></div>
    </div>
    <div class="relay-sec">
      <span class="relay-sec-t" data-t="relaySecTitle">应用授权</span>
      <span class="relay-sec-s" data-t="relayNote">授权允许其他应用使用 MineApp</span>
    </div>
    <div id="relayList" style="margin-top:4px"></div>
  </div>
</div>
<!-- 规则与权限浏览页：从设置页顶部图标进入；点 ⓘ 展开更新与说明，顶栏「规则|权限」切换 -->
<div id="rules" class="sheet">
  <div class="sheet-hd">
    <h2><span data-t="rulesTitle">规则与权限</span><i class="i-dot tip-i" id="rulesInfo" role="button" tabindex="0" aria-controls="rulesCard" aria-expanded="true" aria-label="规则更新">ⓘ</i></h2>
    <div class="rules-tabs" id="rulesTabs">
      <button class="rtab on" data-rtab="rules" data-t="rulesTabRules">规则</button>
      <button class="rtab" data-rtab="perms" data-t="rulesTabPerms">权限</button>
      <button class="rtab" id="optTab" data-rtab="opt" data-t="optTab">系统优化</button>
    </div>
    <button class="close" id="rulesClose" style="margin-left:auto">×</button>
  </div>
  <div class="rule-card" id="rulesCard" style="display:none">
    <div class="rule-top">
      <div id="safeState" class="safe-stat">—</div>
      <button class="edit" id="safeClrBtn" data-t="safeClear" style="padding:0 10px;flex:none;display:none">清除</button>
      <button class="edit" id="safeSyncBtn" data-t="safeDownload" style="padding:0 12px;flex:none">下载</button>
    </div>
    <div class="rule-auto">
      <div class="rule-auto-item">
        <span data-t="safeAuto">每周自动检查规则更新</span>
        <label class="switch"><input type="checkbox" id="safeAutoChk" checked><span class="slider"></span></label>
      </div>
      <div class="rule-auto-item">
        <span data-t="safeShowTags">展示标签</span>
        <label class="switch"><input type="checkbox" id="safeTagChk" checked><span class="slider"></span></label>
      </div>
    </div>
    <div class="idx-note" data-t="safeNote" style="margin:7px 0 0">内置关键系统防变砖红线（离线生效）；按需从官网下载轻量中文识别库（约 1.7 MB，开源 UAD-ng + TelemetryCleaner，零遥测）。</div>
  </div>
  <div class="rule-pane" id="rulesPane">
    <div class="msearch"><input type="search" id="rulesQ" data-tp="rulesSearchPh" placeholder="搜索包名或中文/英文说明" autocomplete="off"></div>
    <div class="sortbar rule-bar" id="rulesBar" style="margin:8px 16px 0;gap:6px">
      <button class="seg on" data-rlv="" data-t="rulesAll">全部</button>
      <button class="seg" data-rlv="u" data-t="sfU">红线</button>
      <button class="seg" data-rlv="e" data-t="sfE">谨慎</button>
      <button class="seg" data-rlv="a" data-t="sfA">进阶</button>
      <button class="seg" data-rlv="r" data-t="sfR">可管</button>
    </div>
    <div class="rule-sum" id="rulesSum"></div>
    <div id="rulesList" style="flex:1;overflow-y:auto;margin-top:6px;padding-bottom:calc(16px + env(safe-area-inset-bottom))"></div>
  </div>
  <div class="rule-pane" id="optPane" style="display:none">
    <div id="optScroll">
      <div class="opt-box">
        <div class="opt-line"><b id="optAutoLabel"></b><label class="switch"><input type="checkbox" id="optWeekly" aria-labelledby="optAutoLabel" disabled><span class="slider"></span></label></div>
        <p class="opt-note" id="optWeeklyNote"></p>
        <p class="opt-note" id="optOffline"></p>
        <div id="optLast"></div>
        <button id="optScan" class="primary" disabled>一键体检</button>
      </div>
      <div id="optRows" aria-live="polite"></div>
    </div>
    <div id="optFoot" style="display:none"><button class="ghost" id="optChosen"></button><button class="primary" id="optAll"></button></div>
  </div>
  <div class="rule-pane" id="permsPane" style="display:none">
    <div class="msearch"><input type="search" id="permsQ" data-tp="permsSearchPh" placeholder="搜索应用名、包名或权限" autocomplete="off"></div>
    <div class="perm-chips" id="permsBar">
      <button class="pchip on" data-pcat="" data-t="permsCatAll">全部</button>
      <button class="pchip" data-pcat="bg_act" data-t="permsCatBgAct">后台调用</button>
      <button class="pchip" data-pcat="rejected" data-t="permsCatRej">已拦截</button>
      <button class="pchip" data-pcat="wake" data-t="permsCatWake">唤醒/后台</button>
      <button class="pchip" data-pcat="loc" data-t="permsCatLoc">定位</button>
      <button class="pchip" data-pcat="clip" data-t="permsCatClip">剪贴板</button>
      <button class="pchip" data-pcat="av" data-t="permsCatAv">相机/麦克风</button>
      <button class="pchip" data-pcat="overlay" data-t="permsCatOverlay">悬浮窗</button>
    </div>
    <div class="perm-sum-row">
      <div class="rule-sum" id="permsSum"></div>
      <button class="perm-ref" id="permsRefBtn" data-t="pwrRefresh">刷新</button>
    </div>
    <div id="permsList" style="flex:1;overflow-y:auto;margin-top:6px;padding-bottom:calc(16px + env(safe-area-inset-bottom))"></div>
  </div>
</div>
<div id="risk" class="risk">
  <div class="risk-box">
    <h3 data-t="riskTitle">使用前请留意</h3>
    <p data-t="riskBody">本软件通过 ADB 直接调用系统命令，能力很强。请勿随意冻结或限制系统必要组件（时钟、桌面启动器、输入法等），否则可能导致闹钟不响、桌面异常、收不到来电等。</p>
    <a class="risk-link" href="https://github.com/henry-97/MineApp/blob/main/docs/TERMS.md" data-t="riskLink">查看完整「使用须知」→</a>
    <p class="risk-foot" data-t="riskFoot">继续使用本软件，即表示自行承担因使用不当造成的风险。</p>
    <div class="risk-btns">
      <button class="ghost" id="riskQuit" data-t="riskQuit">退出</button>
      <button class="primary" id="riskOk" data-t="riskAgree">同意并使用</button>
    </div>
  </div>
</div>
<script>
/* 每次安装（versionCode 变化）只提示并确认一次。
   按 versionCode 判断而不是布尔标记：覆盖安装时 localStorage 会保留，
   只认"同意过"就再也不会弹；只认布尔 false 又每次都弹。 */
/* 只在「全新安装」时提示：标记落 localStorage（覆盖安装保留、卸载清空）。
   老版本用的是按 versionCode 记的 riskOkVer，这里做一次兼容迁移。 */
/* 只在「全新安装」时提示：标记同时落 localStorage 与 SharedPreferences。
   localStorage 会被 WebView 在存储紧张时清掉（实测「过段时间又弹一次」），
   所以 SharedPreferences 那份才是权威，localStorage 只是让首屏不必等异步查询。 */
function riskDecide(showIfNone){
  if (localStorage.getItem('riskOk') === '1' || localStorage.getItem('riskOkVer')) {
    localStorage.setItem('riskOk', '1');
    return;                                  // 本地记着，直接放行
  }
  // 本地没了 → 问后端要权威答案，避免每次都重弹
  fetch('/api/riskok', {method:'POST'})
    .then(function(r){ return r.json(); })
    .then(function(d){
      if (d && d.ok){
        localStorage.setItem('riskOk', '1'); // 补回本地，下次不用再问
        return;
      }
      if (showIfNone) document.getElementById('risk').classList.add('show');
    })
    .catch(function(){
      if (showIfNone) document.getElementById('risk').classList.add('show');
    });
}
riskDecide(true);

</script>
<div id="toast"></div>
<div id="modal" class="modal">
  <div class="modal-box">
    <p id="modal-msg"></p>
    <label class="modal-opt" id="modal-opt"><input type="checkbox" id="modal-opt-cb"><span id="modal-opt-tx"></span></label>
    <div class="modal-btns">
      <button class="ghost" id="modal-cancel" data-t="cancel">取消</button>
      <button class="primary" id="modal-ok" data-t="confirm">确定</button>
    </div>
  </div>
</div>

<script>
var apps = [];
var keep = new Set(JSON.parse(localStorage.getItem('keep') || '[]'));
/* 已由本应用做过 AOT 预编译的包（本地记录；dexopt 全量查询太大，不适合每次刷新跑） */
var aotDone = new Set(JSON.parse(localStorage.getItem('aot') || '[]'));
/* 各应用最后一次前台使用时间（毫秒），供「闲置」排序 */
var idleMap = null;
function saveAot(){ localStorage.setItem('aot', JSON.stringify(Array.from(aotDone))); }

/* 从设备批量拉回 AOT 状态，补进 localStorage 记录。
   重装 / pm clear 后本地记录会清空，但设备上的编译结果还在 —— 不同步就会全显示「未开启」。 */
var aotSynced = false;
var aotSyncing = false;
function syncAot(){
  if (aotSyncing || !adbOk) return;
  aotSyncing = true;
  fetch('/api/aotsync', {method:'POST'})
    .then(function(r){ return r.json(); })
    .then(function(m){
      aotSyncing = false;
      if (!m || typeof m !== 'object' || m.__err) return;
      aotSynced = true;
      // 🔴 以设备状态为准「重建」，不再只增不删：
      //    OTA / 系统清理 / 手动 verify 都会把 speed 降回 speed-profile，
      //    只增的话界面会长期显示「已编译」，与实际不符（2026-12-01 修）。
      var fresh = new Set();
      var seen = {};
      for (var i = 0; i < apps.length; i++){
        var a = apps[i];
        var k = aotKey(a);
        seen[a.pkg] = true;
        var st = m[a.pkg];
        if (st === 'speed') fresh.add(k);                 // speed = 全量 AOT
        else if (st === undefined && aotDone.has(k)) fresh.add(k);  // 设备未报告 → 保留旧值，避免误清
      }
      // 当前列表里没有的包（被过滤/未加载）保留原记录
      aotDone.forEach(function(k){
        var pkg = k.split('@')[0];
        if (!seen[pkg]) fresh.add(k);
      });
      var changed = fresh.size !== aotDone.size;
      if (!changed){ aotDone.forEach(function(k){ if (!fresh.has(k)) changed = true; }); }
      if (changed){ aotDone = fresh; saveAot(); render(); }
    })
    .catch(function(){ aotSyncing = false; });
}
/* AOT 记录按「包名@versionCode」存：应用一更新，versionCode 变了，记录自动失效 ——
   因为 dexopt 产物和 APK 内容绑定，更新后系统会退回 speed-profile，
   继续显示「已编译」就是骗人。 */
function aotKey(a){ return a.pkg + '@' + (a.ver || 0); }
/* 全量编译撞过 570 秒上限的应用（按 pkg@versionCode 记）。
   大应用点一下要白等 10 分钟，还必然失败 —— 再点之前先提醒。 */
var aotTimeout = new Set(JSON.parse(localStorage.getItem('aotTimeout') || '[]'));
function saveAotTimeout(){ localStorage.setItem('aotTimeout', JSON.stringify(Array.from(aotTimeout))); }
var busy = false;
/* 列表刷新中：这期间点定位按钮会落空（列表正在重建 DOM），
   所以先把请求排起来，刷新结束立刻补执行，并给用户一句明确提示。 */
var refreshing = false;
var pendingLoc = null;
function flushPendingLoc(){
  if (!pendingLoc) return;
  var p = pendingLoc;
  pendingLoc = null;
  doLocate(p.pkg, p.label, p.force, p.c, p.now);
}
var sortMode = (function(){
  var s = localStorage.getItem('sortMode');
  return (s === 'mem' || s === 'idle' || s === 'power' || s === 'cpu' || s === 'wake') ? s : 'default';
})();
var grpOpen = (function(){
  var f = false, r = false, d=false;
  try {
    f = localStorage.getItem('grpOpen_frozen') === '1';
    r = localStorage.getItem('grpOpen_restricted') === '1';
    d = localStorage.getItem('grpOpen_disabled') === '1';
  } catch (e) {}
  return { frozen: f, restricted: r, disabled:d };
})();
var hasPss = false;
var memTotal = 0;
var memPct = 0;
var memAvail = 0;
var adbOk = true;
var lastBattery = null;

/* ---------- 多语言 ---------- */
var I18N = {
  zh: {
    perf: '性能模式',
    searchPh: '搜索应用名或包名，点下方按钮切换排序',
    sortDefault: '默认', sortMem: '运存', sortIdle: '闲置', sortPower: '功率',
    sortCpu: 'CPU', sortWake: '唤醒',
    grpCount: '{n} 个', grpSel: '已选 {n}',
    archive: '归档', pinShortcut: '建标', release: '还原', restrict: '限制', unrestrict: '解限',
    empty: '没有匹配的应用', adbOff: '调试未连接', connFail: '连接失败',
    battery: '电池', health: '健康', temp: '℃',
    hGood: '良好', hUnknown: '未知', hOverheat: '过热', hDead: '损坏',
    hOverVolt: '过压', hFailure: '故障', hCold: '过冷',
    statArch: '归档 {a} 个 · 限制 {r} 个',
    infoSel: '已选 <b>{n}</b> · 共 <b>{t}</b>',
    infoMem: '内存 <b>{u}/{g}G</b> ({p}%)',
    memSel: '内存 <b>{u}G</b> ({p}%)',
    clearSel: '清空',
    picked: '已选',
    tagArchived: '已归档', tagSuspended: '已暂停', tagRestricted: '已限制', tagWhite: '白名单', tagSystem: '系统', tagNormal: '正常',
    milletNow: '当前名单 {n} 个',
    milletNote: '把应用加进系统的 doze / standby 白名单（MILLET_NO_RESTRICT_APP），系统不再按「长时间未使用」压制它的后台活动。注意：这不改变 MIUI 界面里的「省电策略」—— 那个开关是 powerkeeper 自己维护的另一套状态，需要到应用信息页单独设成「无限制」。',
    cfmMillet: '保存后白名单会从 {a} 个变成 {b} 个（整体覆盖），确定吗？',
    agoNever: '>24h',
    procs: '进程',
    procMain: '主进程',
    procMulti: '多开',
    procLoading: '加载中…',
    procNone: '无进程',
    bannerFirst: '首次使用：先建立一次调试通道',
    bannerFirstHint: '推荐开启无障碍，手机内即可自动完成无线 ADB 配对。只需连接任意 WLAN 或热点，无需外网。',
    bannerLegacy: '此系统不支持无线调试',
    bannerLegacyHint: 'Android 11 起才提供无线调试。请用数据线连接电脑，执行下面的 adb tcpip 命令。',
    bannerWifiOff: '请先连接任意 WLAN 或外部热点（无需外网）',
    bannerWifiOffHint: '系统无线调试需要已连接 WLAN；单机自带热点无法触发。可连接任意路由器，或用另一台手机/电脑开无外网热点后再回来配对。',
    bannerOpenWifi: '打开 WLAN 设置',
    bannerWifiOffToast: '尚未连接 WLAN：请先连接任意外部 WLAN 或无外网热点，再开始无线配对',
    bannerA11y: '开启无障碍并自动配对',
    bannerAuto: '无线 ADB 自动配对',
    bannerRecoverTitle: '等待 WLAN 自动恢复本地 ADB',
    bannerRecoverWifiHint: '连上可信 WLAN 后会尝试恢复本地 ADB {p}。恢复后可断开 WLAN。',
    bannerRecoverReadyTitle: '重启后尚未恢复本地 ADB',
    bannerRecoverReadyHint: '已具备自动恢复条件，点击下方按钮即可无需电脑恢复本地 ADB {p}。',
    bannerRecoverUntrustedHint: '请查看系统弹窗，仅在信任的 WLAN 上允许调试。若已关闭弹窗，可点下方按钮重试，本次开机不会自动重复请求。',
    bannerRecoverOsBugHint: '系统可能在重启后再次确认网络。请仅在可信 WLAN 上允许调试。',
    bannerRecoverNow: '立即恢复本地 ADB',
    bannerRecovering: '正在恢复本地 ADB…',
    bannerRecoveringHint: '正在恢复。如系统要求确认，请先核对当前 WLAN 是否可信。',
    bannerRecoverOk: '本地 ADB 已恢复',
    bannerRecoverFail: '自动恢复未完成：{m}',
    bannerA11yPending: '等待无障碍连接…',
    bannerPc: '电脑授权：adb tcpip {p}',
    bannerAppInfo: '无障碍变灰被拒？打开应用信息（允许受限设置）',
    bannerA11yToast: '请在系统设置中开启「MineApp无障碍」，返回后会自动继续配对（若变灰被拒，点应用信息右上角 ⋮ 或页面底部 → 允许受限设置）',
    bannerA11yNotReady: '无障碍已授权，但服务尚未连接。请稍候，或重新打开本应用再试',
    bannerOffSafe: '已设置的归档与限制依然生效，待方便时再授权即可',
    loadingList: '读取列表中',
    guideTitle: '开启调试通道',
    guide1: '设置 → 关于手机 → 连点「版本号」7 次，开启开发者选项',
    guide2: '设置 → 更多设置 → 开发者选项 → 打开「USB 调试」',
    guide3: '用数据线连接电脑，在电脑上执行：',
    guide4: '回到本应用，点右上角刷新',
    guide5: '手机弹出「允许 USB 调试吗」时，勾选「一律允许」再点确定',
    portAsk: '自定义其他 adb tcp 端口？', portSet: '点此设置', portSave: '保存',
    portRange: '范围 1024–65535。改完请在电脑上执行上面对应的命令，端口要与这里一致。',
    portBad: '请填 1024–65535 之间的端口',
    portSaved: '端口已改为 {p}，请在电脑上执行：adb tcpip {p}',
    guideNote: '<b>一次限制，永久生效。</b>重启后即使暂未授权，已设置的归档与限制依然有效；不授权只是暂时读不到应用列表、不能新设限制，待方便时再授权（即执行步骤 3、5）即可。<br>软件更新（覆盖安装）不会丢授权 —— adb 的授权记录在系统侧，与安装包无关。',
    ok: '知道了', cancel: '取消', confirm: '确定',
    battTitle: '电池健康度估算 {p}',
    battLevel: '当前电量', battSys: '系统状态',
    battMax: '历史最高', battLast: '最近一次学习', battMin: '历史最低',
    battDesign: '电池设计容量',
    battDesignNote: '部分机型无法读取或双电芯读取偏小，建议&nbsp;&nbsp;<a href="#" id="lnkBattSet">查看</a>&nbsp;&nbsp;后手动填写覆盖，留空恢复自动。<br>建标保活时间：退台后默认 30s 自动归档，上限 21600s（6h）。',
    battDesignSaved: '已保存：{n} mAh',
    battDesignCleared: '已清空，回到自动估算',
    battDesignBad: '请填 1000~30000 之间的数值',
    shortcutKeep: '建标保活',
    shortcutKeepSaved: '建标保活时间已设为 {n}s',
    shortcutKeepReset: '建标保活时间已恢复默认 30s',
    shortcutKeepBad: '请填 1~21600 之间的秒数（上限 6 小时）',
    battDesignLow: '检测到设计容量（{d} mAh）比实测学习容量（{m} mAh）还小，健康度已按 100% 封顶。建议核对机型参数后重新填写。',
    /* 🔴 这四个键是**动态拼接**用的（'battDesign' + 'User'），
       代码里不会出现带引号的 'battDesignUser'，按「未被引用」删掉会让界面
       直接显示成 battDesignUser 这种原始键名（实测踩到）。别删。 */
    battDesignAuto: '系统读取',
    battDesignDefault: '系统读不到，估算',
    battDesignDevice: '按机型表匹配',
    battDesignUser: '手动设置',
    battNote: '健康度按平滑后的满电学习值与设计容量估算。历史高低值仅供参考。厂商系统可能采用不同算法，请以系统的电池健康页面为准。',
    cellTitle: '双电芯校准', cellCap: '学习容量', cellVolt: '功率计算', cellAuto: '自动', cellRaw: '原始值', cellDouble: '容量 ×2', cellPack: '电压 ×2', cellSave: '应用校准',
    cellHint: '仅当系统按单节上报时才需要换算。已是整组电压或容量时不再翻倍。设计容量请在设置中填写整机等效值。',
    cellLearned: '双电芯等效容量 · 原始 {n} mAh ×2', cellVolts: '估算组电压 · {n} V ×2',
    cellUnchanged: '当前保留系统读数', cellBase: '估算基准', cellSmooth: '平滑后的容量',
    tSaved: '已保存 {n} 个应用', tCompiling: '正在编译，请稍候',
    tFail: '操作失败：{m}', tCompiled: '预编译完成 {n}s', tReverted: '已取消预编译 {n}s',
    tAlready: '已经是 AOT 状态，无需重复编译',
    tNotAot: '本来就没有全量编译，无需取消',
    cfmAotTimeout: '「{n}」上次全量编译超时了（系统上限 9.5 分钟，这个应用太大编不完）。\n系统默认的 speed-profile 已经在生效，不影响日常使用。\n再试一次吗？',
    tLowMem: '可用内存只剩 {n}M，全量编译几乎一定失败，请先清理后台',
    tCleared: '已清空选择', tConnFail: '无法连接服务：{m}', tAdbOff: '调试未连接',
    tPerfNoAdb: '未能确认切换，请稍后重试',
    tPerfOn: '已开启', tPerfOff: '已关闭',
    tNameOk: '名称已更新，桌面图标稍后刷新', tNameFail: '已保存，桌面名称未能修改',
    tuneTitle: '性能调优',
    tunePerf: '性能模式', tunePerfSub: '提速省电',
    tuneSave: '省电模式', tuneSaveSub: '限制后台活动以延长续航',
    tuneBal: '均衡模式', tuneBalSub: '默认的功耗与性能折中',
    tunePinScreenKeep: '建标亮屏保活',
    tunePinScreenKeepSub: '亮屏期间暂不计时、始终保活，息屏后才按建标保活时长（{s}s）倒计时归档',
    tunePinScreenKeepOn: '已开启建标亮屏保活（亮屏常保活，息屏 {s}s 后归档）',
    tunePinScreenKeepOff: '已关闭建标亮屏保活（恢复切到后台即倒计时）',
    tuneClean: '息屏后清理内存',
    tuneCleanSub: '息屏超过等待时间后清理可安全回收的后台缓存（不强停音乐/导航/推送）',
    tuneCleanWait: '等待时间',
    tuneCleanUnit: '分钟',
    tuneCleanPreset: '{m}分',
    tuneCleanOn: '已开启息屏后清理内存（息屏 {m} 分钟后执行）',
    tuneCleanOff: '已关闭息屏后清理内存',
    tuneCleanMinSaved: '息屏清理等待时间已设为 {m} 分钟',
    tuneCleanMinReset: '等待时间已恢复默认 5 分钟',
    tuneCleanMinBad: '请填 1~180 之间的分钟数',
    tuneGpu: 'GPU 调优', tuneGame: '游戏周期优化',
    tuneGpuSub: '建议保持系统默认设置',
    tuneGameSub: '建议保持系统默认设置',
    tuneFreezer: '暂停执行已缓存的应用（墓碑机制）',
    tuneFreezerSub: '部分ROM会强制覆盖此项',
    tuneFreezerSaved: '已保存，重启手机后生效',
    milletTitle: 'Millet 白名单', milletSub: '豁免后台限制的应用，当前 {n} 个',
    edit: '编辑', save: '保存',
    rootNote: '以下项目需要 root，当前仅显示',
    rtName: '实时调度 RT', tempLimit: '温度限制阈值', bootMode: '开机默认模式', governor: 'CPU 调度器',
    settings: '设置', secName: '应用名称', secTheme: '主题', secLang: '语言',
    hisTitle: '操作历史', hisLimitLb: '保存条数',
    relayTitle: '应用安装与授权', nameAuto: '自动',
    relaySecTitle: '应用授权',
    relayNote: '授权允许其他应用使用 MineApp',
    relayEmpty: '还没有授权任何应用',
    relayOn: '已授权', relayOff: '已取消授权', relayFail: '授权失败',
    relayNoSig: '读不到该应用的签名，无法授权',
    apkInstTitle: 'ADB 安装本地安装包',
    apkInstDesc: '选择本机 .apk 或 .apk.1 文件通过 ADB 命令直接安装，可避免部分系统拦截非官方来源应用。',
    apkPickBtn: '选择文件（.apk / .apk.1）',
    apkPicking: '正在打开文件选择器…',
    apkReading: '正在校验安装包…',
    apkInstalling: '正在通过 ADB 安装…',
    apkOk: '安装成功',
    apkOkCd: '安装成功（{s}s 后自动清除）',
    apkOkSelf: '安装完成，应用即将重启',
    apkShareBusy: '正在提取安装包…',
    apkShareOk: '已提取 {n}（{s}）',
    apkShareSplitOk: '该应用含 {c} 个分包，已打包为 {n}（{s}）',
    apkShareNotFound: '未找到该应用的安装包文件',
    apkShareUnreadable: '无法读取该应用的安装包路径',
    apkShareFail: '提取或分享安装包失败',
    bkTitle: '归档与限制列表备份',
    bkDesc: '按首页状态备份归档和限制名单。恢复时，可另选是否对缺少完整记录的应用执行标准限制。',
    bkDirLb: '保存位置',
    bkDirChange: '修改',
    bkDirReset: '恢复默认',
    bkSave: '备份列表',
    bkShare: '分享列表',
    bkImport: '读取恢复',
    bkSaving: '正在保存备份…',
    bkSharing: '正在生成分享文件…',
    bkPicking: '正在打开文件选择器…',
    bkRestoring: '正在一键恢复…',
    bkCountFmt: '归档 {a} · 限制 {r}',
    bkNeedList: '应用列表尚未就绪，请先连接调试通道并刷新后再操作',
    bkEmptyList: '当前没有已归档或已限制的应用可备份',
    bkSaveOk: '备份已保存（归档 {a} · 限制 {r}）',
    bkSaveFail: '保存备份失败，请检查目录权限或恢复默认下载目录',
    bkDirUpdated: '已修改备份保存位置：{d}',
    bkDirResetOk: '已恢复默认保存位置：Download/MineApp',
    bkShareOk: '已生成备份文件，正在打开系统分享',
    bkShareFail: '分享备份列表失败',
    bkBadFile: '所选文件不是有效的 MineApp 备份 JSON',
    bkTooLarge: '文件过大，不是有效的列表备份文件',
    bkConfirmTitle: '确认恢复备份列表',
    bkConfirmBody: '备份文件：{f}{meta}\n\n• 归档：共 {ta} 个 → 待归档 {na} 个（已归档 {ea} · 未安装跳过 {ma}）\n• 限制：共 {tr} 个 → 待限制 {nr} 个（已限制 {er} · 未安装跳过 {mr}）{warn}',
    bkRedlineWarn: '\n\n⚠️ 注意：待归档列表包含 {u} 个系统红线组件，请确认该备份来自本机且可信。',
    bkRestoreGo: '一键恢复',
    bkNothingToDo: '列表中的应用均已生效或当前设备未安装，无需重复恢复',
    bkRestoreDone: '恢复完成：归档 {fa} 个、限制 {ra} 个',
    bkRestoreFailPart: '恢复完成：归档 {fa}（失败 {ff}）、限制 {ra}（失败 {rf}）',
    bkRestoreOffline: '调试通道未连接，请先连接本地 ADB 后再恢复',
    bkRestoreFail: '恢复失败，请检查调试连接后重试',
    apkErrOffline: '调试通道未连接，请先连接本地 ADB / 调试通道后再安装',
    apkErrUnauth: '本地 ADB 尚未授权，请在系统授权弹窗点击允许后再试',
    apkErrBusy: '已有安装任务正在进行，请稍候',
    apkErrPicker: '未能打开系统文件选择器',
    apkErrExt: '仅支持 .apk 或 .apk.1 格式的安装包',
    apkErrNotApk: '所选文件不是有效的 Android 安装包（缺少清单或文件损坏）',
    apkErrRead: '读取所选文件失败，请重新选择',
    apkErrStage: '写入临时目录失败，请检查存储空间与调试通道',
    apkErrRestricted: '系统拦截了 ADB 安装：请在开发者选项开启「USB 安装」后重试',
    apkErrDowngrade: '已安装更高版本，请先卸载旧版后再安装',
    apkErrIncompat: '签名与已安装版本不一致，请先卸载旧版再安装',
    apkErrAbi: '安装包架构（ABI）与当前设备不兼容',
    apkErrStorage: '设备存储空间不足，无法完成安装',
    apkErrSdk: '安装包要求的 Android 版本与当前系统不兼容',
    apkErrTestOnly: '该安装包为测试包（testOnly），系统拒绝普通安装',
    apkErrInvalid: '安装包解析失败，文件可能损坏或不完整',
    apkErrDenied: '当前调试通道权限受限，请检查开发者选项设置',
    apkErrTimeout: '安装超时或系统确认弹窗未通过，请重试',
    apkErrGeneric: '安装失败',
    hisLimitNote: '0=不保存，最大值10000',
    hisEmpty: '还没有操作记录', hisClear: '清空',
    hisClearAsk: '确定清空全部操作记录？此操作不可撤销。',
    op_freeze: '归档', op_unfreeze: '还原', op_shortcut: '建标', op_restrict: '限制', op_unrestrict: '解限',
    themeAuto: '自动', themeLight: '浅色', themeDark: '深色',
    langAuto: '自动', langZh: '中文', langEn: 'English',
    perfTip: '性能模式',
    perfNote: '<b>放开主频，管住后台。</b>前台任务按需提速，完成后由系统自动调频。建议在应用列表中限制不需要常驻的应用，减少后台唤醒、联网和刷新。',
    secTip: '界面提示', tipHelp: '控制界面上那些 ⓘ 提示要不要显示。',
    keepCard: '后台卡片',
    aotKeep: '保持AOT', aotOn: '已开启 AOT 保持', aotOff: '已关闭 AOT 保持',
    aotPending: '待补做 ', aotDone: '已保持 ',
    keepNote: '本App实测后台能耗低到测不出，而显示卡片易被误杀，按需开启。建议允许&nbsp;&nbsp;<a href="#" id="lnkNotif">通知</a>&nbsp;&nbsp;和&nbsp;&nbsp;<a href="#" id="lnkAuto">自启动</a>&nbsp;&nbsp;，并将&nbsp;&nbsp;<a href="#" id="lnkPower">电源管理设为无限制</a>&nbsp;&nbsp;，以免被杀。<br>保持AOT：2-5点息屏满电充电，自动补编更新失效应用。',
    keepHidden: '已隐藏后台卡片', keepShown: '已显示后台卡片',
    keepFail: '系统没接受这个设置',
    extRepo: 'GitHub GPL-3.0 开源', extFund: '打赏',
    updCheck: '检查',
    updCurrent: 'v {v}', updLatest: '已是最新版本 {v}',
    updLatestShort: '已是最新', updNewShort: '发现 v {v}',
    updFailShort: '检查失败', updCheckingShort: '检查中', updRestart: '将自动重启',
    updNew: '发现新版本 {v}', updOpen: '去下载', updFail: '检查失败，请检查网络',
    updPermNote: '反馈 QQ 群：106752430',
    updInstall: '更新', updFinishing: '安装中', updDone: '完成',
    updInstallDone: '安装完成，应用即将重启', updInstallFail: '应用内安装失败，已改为浏览器下载',
    updNeedAllow: '已打开系统安装器，请点「允许」完成安装',
    updOpenIt: '已装好，请从桌面打开新版本',
    updAuto: '每 24 小时自动检查并更新',
    updAutoOn: '已开启自动检查更新', updAutoOff: '已关闭自动检查更新',
    logSharing: '正在导出应用日志…', logShareFail: '日志导出失败：{m}',
    extLicense: '本项目(GPL-3.0)禁止自行闭源分发；需商务合作请提 Issue。',
    sfU: '红线', sfE: '谨慎', sfA: '进阶', sfR: '可管',
    sfTitleU: '系统红线组件（严禁归档）',
    sfTitleE: '谨慎操作组件',
    sfTitleA: '进阶可管组件',
    sfTitleR: '推荐可管组件',
    sfAdvU: '建议：保留默认状态。归档或停用可能导致黑屏、卡开机、断网或权限/ADB 通道失效。',
    sfAdvE: '建议：若非明确不需要对应功能，请保留；实在想控后台优先「限制」观察，勿直接归档。',
    sfAdvA: '建议：不依赖该组件功能时可「限制」或「归档」；如遇相关特性失效，随时可「还原」。',
    sfAdvR: '建议：通常为预装/推广/遥测或可选服务，可放心「限制」或「归档」，随时可还原。',
    sfSrcHome: '来源：本机实时保护（当前默认桌面）',
    sfSrcIme: '来源：本机实时保护（当前默认输入法）',
    sfSrcBuiltin: '来源：内置防变砖红线（离线生效）',
    sfSrcDict: '来源：可选离线词典（UAD-ng / TelemetryCleaner）',
    sfSrcWebDaily: '来源：网络公开信息',
    sfSrcUad: '来源：UAD-ng 公开词典',
    sfSrcTelemetry: '来源：TelemetryCleaner 公开词典',
    sfSrcUnicanta: '来源：unicanta 公开词典',
    sfSrcCurated: '来源：MineApp 维护规则',
    sfSrcEx: '来源：MineApp 独家反馈（在线查询，仅发送包名）',
    sfSrcUnknown: '来源：暂未收录',
    sfSrcTail: '，仅供参考，adb管理不当有数据丢失风险，请充分判断，谨慎管理',
    sfExTag: 'MineApp 独家',
    sfRefBadge: '(仅供参考)',
    sfEmpty: '暂无详细说明。',
    sfUnlistedTitle: '暂未收录',
    sfUnlistedDesc: '该应用暂未收录，如有相关信息，欢迎反馈',
    sfFbBtn: '反馈', sfFbTitle: '反馈应用信息',
    sfFbLvLabel: '建议分级（可选）：',
    sfFbPh: '请填写这个包卸载或归档后，会影响什么功能（例如：停用后无法打开系统相册、无明显影响等）',
    sfFbNote: '提交至官网（feedback.mineapp.download），仅含包名、机型/ROM 类别与你填写的说明，不含个人隐私。',
    sfFbSubmit: '提交', sfFbSending: '提交中…',
    sfFbShort: '请至少填写 2 个字的功能影响说明',
    sfFbOk: '感谢反馈！已提交至官网审核',
    sfFbLimit: '提交过于频繁，请稍后再试',
    sfFbFail: '提交失败：{m}',
    rulesTitle: '规则与权限', rulesSearchPh: '搜索包名或中文/英文说明',
    optTab:'系统优化', rulesTabRules: '规则', rulesTabPerms: '权限',
    rulesAll: '全部', rulesEmpty: '没有匹配的规则', rulesMore: '上滑加载更多…',
    rulesSrcHome: '本机桌面', rulesSrcIme: '本机输入法', rulesSrcBuiltin: '内置', rulesSrcDict: '词典',
    rulesSrcWebDaily: '网络公开信息', rulesSrcUad: 'UAD-ng', rulesSrcTelemetry: 'TelemetryCleaner',
    rulesSrcUnicanta: 'unicanta', rulesSrcCurated: 'MineApp 维护',
    permsSearchPh: '搜索应用名、包名或权限', permsLoading: '正在按需读取系统权限调用记录…',
    permsEmpty: '暂无匹配调用记录', permsSumFmt: '近期 {n} 条记录 · 按时间倒序（零后台监控）',
    permsCatAll: '全部', permsCatBgAct: '后台调用', permsCatRej: '已拦截', permsCatWake: '唤醒/后台',
    permsCatLoc: '定位', permsCatClip: '剪贴板', permsCatAv: '相机/麦克风', permsCatOverlay: '悬浮窗',
    permsEvRej: '已拦截', permsStFg: '前台', permsStFgsvc: '前台服务', permsStBg: '后台', permsStCch: '缓存后台', permsStPers: '系统常驻',
    permsAgoFmt: '{t}前',
    safeAuto: '每周自动检查规则更新',
    safeAutoOn: '已开启每周自动检查规则更新', safeAutoOff: '已关闭每周自动检查规则更新',
    safeShowTags: '展示标签',
    safeShowTagsOn: '主界面已开启规则标签展示', safeShowTagsOff: '主界面已隐藏规则标签',
    safeDownload: '下载', safeUpdate: '更新',
    safeSyncing: '下载中…', safeClear: '清除',
    safeNote: '内置关键系统防变砖红线（离线生效）；按需下载公开识别库，下载后只保留本机已安装包，并显示修剪后的条数和大小。规则仅供参考，adb管理不当有数据丢失风险，请充分判断，谨慎管理。',
    safeStateBuiltin: '仅内置红线（{n} 条）',
    safeStatePub: '本机 {n} 条公开信源',
    safeStateEx: '{ex} 条 MineApp 独家反馈',
    safeExOffline: '独家反馈需联网查看',
    safeSyncOk: '识别库已更新：本机保留 {n} 条公开信源 · {ex} 条独家反馈（{kb} KB）',
    safeSyncSame: '识别库已是最新：本机保留 {n} 条公开信源 · {ex} 条独家反馈',
    safeSyncVersionOld: '版本过低，请先更新到最新版',
    safeSyncFail: '识别库下载失败：{m}',
    safeSyncNone: '识别库已下载；本机未匹配到公开信源条目，未覆盖现有离线词典',
    safeSyncIncomplete: '本机应用列表读取不完整，已保留现有词典；请确认 ADB 已连接后重试',
    safeCleared: '已清除离线识别库，保留内置防变砖红线',
    sfWarnArchTitle: '防变砖安全警告',
    sfWarnRestTitle: '系统红线提醒',
    sfWarnIntro: '本次选中了高危或需谨慎处理的系统组件，归档后可能导致黑屏、卡开机或核心功能失效：',
    sfWarnRestIntro: '本次选中了核心系统红线组件，限制后台可能影响桌面、来电、权限或 ADB 通道：',
    sfWarnMore: '… 其余 {n} 项省略',
    sfWarnSkip: '跳过风险项，仅归档其余 {n} 个（推荐）',
    sfWarnSkipRest: '跳过红线项，仅限制其余 {n} 个（推荐）',
    sfWarnForce: '仍全部归档（自担风险）',
    sfWarnForceRest: '仍全部限制（自担风险）',
    sfWarnCancelSafe: '取消操作（推荐）',
    opsBtn: '权限',
    opsTitle: '后台权限与行为',
    opsLoading: '正在读取系统 AppOps 记录…',
    opsSecBg: '后台运行与唤醒（可按需开关）',
    opsSecPriv: '敏感权限近期记录（系统原生只读审计）',
    opsNote: '数据直接读自 Android 原生 AppOps，仅在点开时查一次，零后台监听。',
    opsNever: '无近期记录',
    opsAccess: '最近调用 {t} 前',
    opsReject: '最近拦截 {t} 前',
    opsDur: '持续 {d}',
    opsAllow: '允许', opsDeny: '禁止', opsFg: '仅前台', opsDefault: '默认',
    opsSetOk: '{op} 已设为{m}',
    opsSetFail: '权限修改失败：{m}',
    opsCritWarn: '该应用属于系统红线组件，禁止后台权限可能影响系统稳定或调试通道，请谨慎操作。',
    op_RUN_IN_BACKGROUND: '后台运行',
    op_RUN_ANY_IN_BACKGROUND: '任意后台运行',
    op_WAKE_LOCK: '保持唤醒（阻止休眠）',
    op_START_FOREGROUND: '启动前台服务',
    op_SCHEDULE_EXACT_ALARM: '精确闹钟定时唤醒',
    op_COARSE_LOCATION: '粗略定位',
    op_FINE_LOCATION: '精确定位',
    op_READ_CLIPBOARD: '读取剪贴板',
    op_CAMERA: '调用摄像头',
    op_RECORD_AUDIO: '麦克风录音',
    op_SYSTEM_ALERT_WINDOW: '悬浮窗',
    pwrTitle: '实时功率', pwrCharging: '充电中', pwrDischarging: '放电中', pwrFull: '已充满',
    pwrChgShort: '充电', pwrDisShort: '放电', pwrFullShort: '已充满',
    pwrRefresh: '刷新', pwrUnsupported: '当前设备未提供实时电流',
    pwrRankBtn: '查看应用耗电排行',
    pwrRankTitle: '应用耗电排行',
    pwrRankLoading: '正在读取系统 batterystats…',
    pwrRankSub: '自上次充满至今 · 估算总耗电 {t} mAh（屏幕 {s} mAh）',
    pwrRankEmpty: '暂无应用耗电记录（可能刚拔电或尚未累积统计）',
    pwrRankNote: '点击任意应用可跳转至主列表并筛选该应用；按需读取系统 batterystats，零后台采样。',
    pwrDualNote: '功率按电池端电流与电压估算，受手机自身耗电和转换损耗影响，不能用来判断充电器的输出功率。',
    riskTitle: '使用前请留意',
    riskBody: '本软件通过 ADB 直接调用系统命令，能力很强。请勿随意冻结或限制系统必要组件（时钟、桌面启动器、输入法等），否则可能导致闹钟不响、桌面异常、收不到来电等。',
    riskLink: '查看完整「使用须知」→',
    riskFoot: '继续使用本软件，即表示自行承担因使用不当造成的风险。',
    riskAgree: '同意并使用', riskQuit: '退出',
    secIcon: '应用图标', listPics: '展示列表内应用图标', iconExpand: '展开', iconCollapse: '折叠', loading: '读取中…',
    secAgo: ' 秒前', minAgo: ' 分钟前', locating: '正在寻找应用（碰屏幕可停止）',
    locFound: '已找到 {n}', locNotFound: '没找到 {n}',
    idxTitle: '初始化应用查找', idxStart: '开始', idxRunning: '处理中…',
    a11yKeep: '保持无障碍', a11yKeepOn: '已开启：有 ADB 时自动维持无障碍权限', a11yKeepOff: '已关闭：需要无障碍时将每次提醒授权',
    idxA11yManualTitle: '需要无障碍权限',
    idxA11yManualBody: '你已关闭「保持无障碍」，本应用不会自动开启无障碍服务。可点击下方按钮通过当前 ADB 单次授权，或前往系统设置手动开启。',
    a11yGrantAdb: '用 ADB 授权无障碍',
    a11yGranting: '正在通过 ADB 授权无障碍…',
    a11yGrantOk: '已通过 ADB 授权无障碍，正在继续…',
    a11yGrantFail: 'ADB 自动授权未生效（部分 Android 15+ 机型限制），请先点「打开应用信息」允许受限设置后再手动开启',
    a11yOpenAppInfo: '打开应用信息（允许受限设置）',
    a11yRestrictedTip: '若无障碍项变灰被拒（如联想 ZUI / 类原生系统）：先点「打开应用信息」→ 右上角 ⋮（Android 15 在页面最底部）→ 开启「允许受限设置」，再返回打开无障碍。',
    chanTitle: '执行通道',
    bootRecTitle: '重启自恢复 ADB',
    bootRecNote: '<b style="color:var(--green)">强烈建议开启</b> · 重启连 WLAN 自动恢复',
    bootRecOsBugNote: 'Android 11/12 系统原生 Bug 会导致重启清空 WLAN 信任记录，需点一次「允许」后自动恢复',
    bootRecReady: '已就绪', bootRecNotReady: '未就绪',
    bootRecUntrusted: '需信任当前 WLAN',
    bootRecBlockedHint: '当前系统限制写入无线调试设置，暂不支持重启自恢复',
    bootRecNeedPermHint: '未就绪：请先保持调试连接以自动授予权限',
    bootRecGuidePair: '重启自恢复 ADB 当前「未就绪」：需要先在「无线 ADB」模式下完成一次无线配对。\n\n配对完成后可随时切回 Shizuku 或其他通道，重启连上已信任 WLAN 仍会自动恢复本地 ADB 5555 并无缝兜底。\n\n是否现在切换到「无线 ADB」并开始自动配对？',
    bootRecOn: '已开启重启自动恢复', bootRecOff: '已关闭重启自动恢复',
    rebootBtn: '重启',
    rebootAsk: '确定现在重启手机？\n重启后会尝试恢复本地 ADB。若系统要求确认，请在可信 WLAN 上手动恢复。',
    rebootAskUnready: '确定现在重启手机？\n当前尚未具备重启自恢复条件（需先完成无线配对并自动授予权限），重启后需重新授权 ADB。',
    rebootNoAdb: '当前调试通道未连接，无法在应用内重启',
    rebooting: '正在重启手机…',
    rebootFail: '重启命令执行失败',
    szAsk: '授权', szOk: 'Shizuku 已授权', szNoPerm: 'Shizuku 未授权',
    szNotRunning: 'Shizuku 没在运行：请先打开 Shizuku App，用「无线调试启动」或「root 启动」把它跑起来',
    szAskFail: '申请授权失败，请确认 Shizuku 已启动后重试',
    szGranted: '已获得 Shizuku 授权', szWait: '请在 Shizuku 的弹框里点「允许」',
    idxHintNone: '还没有建立应用索引 —— 查找应用会很慢。<b>点此构建</b>',
    idxHintOff: '不再提示',
    safeHintNone: '尚未下载完整应用识别规则（约 1.7 MB）—— 仅内置核心红线。<b>去下载</b>',
    idxReadFailed: '没有读到可用的桌面图标。请回到桌面确认有图标，或开启 MineApp 无障碍服务后重试。',
    idxDisconnected: '当前调试通道未连接。请开启 MineApp 无障碍服务，或先连接管理通道再使用经典查找。',
    idxProbeFailed: '暂时无法确认模拟操作权限。请检查调试连接，或使用无障碍服务。',
    idxBridgeErr: '接口未注册：{m}（应用装的是旧版或构建异常，请反馈 issue）',
    idxA11yTitle: '无障碍没能自动开启',
    idxA11yBody: '请在系统设置中开启 MineApp 无障碍服务，或使用下方可用的授权方式。',
    idxClassic: '经典查找',
    idxOpenA11y: '去开启无障碍',
    idxClassicOff: '经典查找不可用：当前系统不允许模拟点击',
    injectTitle: '开启「USB 调试（安全设置）」',
    injectText: '允许通过 USB 调试修改权限或模拟点击',
    injectBody: '系统拦截了模拟点击，应用查找无法继续。请到「开发者选项」打开「USB 调试（安全设置）」—— 它下面写着「允许通过 USB 调试修改权限或模拟点击」，不要开成上面那个「USB 调试」。打开后重启手机（这个开关必须重启才生效），再回来点「开始」。',
    idxHintPartial: '索引还没建完 —— 部分应用没有定位按钮。<b>点此继续</b>',
    locAskTitle: '还没初始化查找索引',
    locAskBody: '直接查找要一页一页翻桌面、逐个开文件夹，可能需要几十秒；初始化会把所有应用的位置记下来，之后查找几乎秒出。\n初始化约需几分钟，期间可以随时操作手机打断，下次接着来。建议先初始化。',
    locAskInit: '先初始化（推荐）', locAskDirect: '直接查找',
    locStaleTitle: '查找索引已过期',
    locStaleBody: '桌面变动之后，之前建的位置索引可能已经不准，定位会退化成逐页翻找，可能要几十秒。\n建议重建一次（几分钟），之后查找几秒内就能出结果。',
    locSlowTip: '没有可用索引，正在逐页查找，可能要几十秒。建议先到设置页「初始化应用查找功能」',
    locWaitRefresh: '正在刷新列表，完成后自动定位',
    idxNote: '遍历桌面建立应用位置索引，用于应用查找，可随时打断、续建。推荐无障碍路径，速度更快。 <b id="idxAt" style="color:var(--ink2);font-weight:600"></b>',
    idxAgeMin: '上次完成：{n} 分钟前', idxAgeHour: '上次完成：{n} 小时前', idxAgeDay: '上次完成：{n} 天前',
    idxDone: '索引完成，共 {n} 个应用', idxPaused: '已暂停，下次点「开始」接着来', idxFail: '索引构建失败，建议反馈 issue（附机型与桌面信息），以便持续更新',
    perfPausedTitle: '系统频繁关闭性能模式',
    perfPausedBody: '最近 1 分钟内被系统关闭了 {n} 次（{when}）。\n'
      + '为避免和系统反复拉锯，已暂停自动维持性能模式。\n'
      + '请先确认电量与温度正常。\n'
      + '再次手动打开性能模式即可恢复自动维持。',
    icSq: '方块', icCl: '四叶草', icG: '墨绿', icY: '金色', icK: '黑色',
    tIconOk: '图标已切换，桌面可能需要几秒刷新', tIconFail: '图标切换失败',
    tBusy: '正在处理，请稍候',
    tNoArchivable: '所选应用中没有可归档的',
    tNoArchived: '所选应用中没有已归档的',
    tNoIconShortcut: '所选应用均无桌面图标，无法建标',
    tShortcutSkip: '（跳过 {n} 个无桌面图标）',
    cfmShortcutPerm: '系统拦截了桌面快捷方式创建，请先开启「桌面快捷方式」权限。\n\n是否立即前往本应用权限页开启？',
    tPickRestrict: '请先勾选要限制的应用',
    tPickUnrestrict: '请先勾选要解除限制的应用',
    cfmArchive: '归档所选的 {n} 个应用？\n\n还原后，大多数个人应用可保留全部数据和登录状态。少数系统应用可能需要重新登录。',
    cfmRestrict: '将限制 {n} 个应用的后台运行。可能影响通知、后台服务和唤醒。仅撤销可核验的本次修改。',
    cfmUnrestrict: '按记录恢复 {n} 个应用。原有设置保留，历史原值未知或冲突时不覆盖。',
    cfmRelease: '还原 {n} 个应用？',
    running: '正在处理 {n} 个…',
    tDone: '{w}完成：成功 {ok} 个',
    tDoneFail: '，失败 {n} 个',
    tRunFail: '{w}失败：{m}',
    tUnknown: '未知错误',
    tAdbNoRun: '调试未连接，操作未执行',
  },
  en: {
    perf: 'Performance',
    searchPh: 'Search app or package, tap below to sort',
    sortDefault: 'Default', sortMem: 'RAM', sortIdle: 'Idle', sortPower: 'Power',
    sortCpu: 'CPU', sortWake: 'Wakeups',
    grpCount: '{n}', grpSel: '{n} selected',
    archive: 'Archive', pinShortcut: 'Shortcut', release: 'Restore', restrict: 'Restrict', unrestrict: 'Unrestrict',
    empty: 'No matching apps', adbOff: 'ADB off', connFail: 'Failed',
    battery: 'Battery', health: 'Health ', temp: '℃',
    hGood: 'Good', hUnknown: 'Unknown', hOverheat: 'Overheat', hDead: 'Dead',
    hOverVolt: 'Over volt', hFailure: 'Failure', hCold: 'Cold',
    statArch: '{a} archived · {r} restricted',
    infoSel: 'Selected <b>{n}</b> · Total <b>{t}</b>',
    infoMem: 'RAM <b>{u}/{g}G</b> ({p}%)',
    memSel: 'RAM <b>{u}G</b> ({p}%)',
    clearSel: 'Clear',
    picked: 'Picked',
    tagArchived: 'Archived', tagSuspended: 'Suspended', tagRestricted: 'Restricted', tagWhite: 'Allowlisted', tagSystem: 'System', tagNormal: 'Normal',
    milletNow: 'currently {n}',
    milletNote: 'Adds the app to the system doze / standby allowlist (MILLET_NO_RESTRICT_APP) so the OS stops throttling it as "unused". Note: this does NOT change the battery policy in MIUI\'s UI — that toggle is separate state kept by powerkeeper and has to be set to "No restrictions" on the app-info page.',
    cfmMillet: 'Saving replaces the allowlist: {a} → {b}. Continue?',
    agoNever: '>24h',
    procs: 'procs',
    procMain: 'main',
    procMulti: 'dual',
    procLoading: 'Loading…',
    procNone: 'No processes',
    bannerFirst: 'First-time setup: establish a debug channel',
    bannerFirstHint: 'Recommended: enable accessibility to pair ADB over Wi-Fi entirely on the phone. Any WLAN or hotspot is enough; internet access is not required.',
    bannerLegacy: 'Wireless debugging is not available on this Android version',
    bannerLegacyHint: 'Wireless debugging requires Android 11 or newer. Connect a PC with a cable and run the adb tcpip command below.',
    bannerWifiOff: 'Connect to any WLAN or external hotspot first (no internet needed)',
    bannerWifiOffHint: 'Android Wireless debugging requires an active Wi-Fi connection; a phone cannot connect to its own hotspot. Join any router or another device’s offline hotspot, then return to pair.',
    bannerOpenWifi: 'Open WLAN settings',
    bannerWifiOffToast: 'Not connected to Wi-Fi: join any external WLAN or offline hotspot before pairing.',
    bannerA11y: 'Enable accessibility and pair',
    bannerAuto: 'Pair ADB over Wi-Fi',
    bannerRecoverTitle: 'Waiting for WLAN to restore local ADB',
    bannerRecoverWifiHint: 'Connect to trusted Wi-Fi to try restoring local ADB {p}. Wi-Fi can be turned off afterwards.',
    bannerRecoverReadyTitle: 'Local ADB awaiting post-reboot restore',
    bannerRecoverReadyHint: 'Auto-recovery is ready — tap below to restore local ADB {p} without a PC.',
    bannerRecoverUntrustedHint: 'Only allow debugging on a trusted network. If you closed the prompt, retry below. No repeated automatic requests this boot.',
    bannerRecoverOsBugHint: 'Android may request confirmation again after reboot. Only allow debugging on trusted Wi-Fi.',
    bannerRecoverNow: 'Restore local ADB now',
    bannerRecovering: 'Restoring local ADB…',
    bannerRecoveringHint: 'Restoring. If prompted, check that you trust this Wi-Fi network first.',
    bannerRecoverOk: 'Local ADB restored',
    bannerRecoverFail: 'Auto-restore incomplete: {m}',
    bannerA11yPending: 'Waiting for accessibility…',
    bannerPc: 'Use a PC: adb tcpip {p}',
    bannerAppInfo: 'Greyed out? Open app info (restricted settings)',
    bannerA11yToast: 'Enable "MineApp Accessibility" in Settings; pairing continues automatically when you return (if greyed out, allow restricted settings in App info).',
    bannerA11yNotReady: 'Accessibility is enabled, but the service is not connected yet. Wait a moment or reopen the app.',
    bannerOffSafe: 'Your archives and restrictions stay in effect — re-authorise whenever convenient',
    loadingList: 'Loading list…',
    guideTitle: 'Enable the ADB channel',
    guide1: 'Settings → About phone → tap "Version" 7 times to unlock Developer options',
    guide2: 'Settings → Additional settings → Developer options → turn on "USB debugging"',
    guide3: 'Connect to a PC with a cable, then run:',
    guide4: 'Return to this app and tap refresh at the top right',
    guide5: 'When "Allow USB debugging?" appears, tick "Always allow" and confirm',
    portAsk: 'Use a different adb tcp port?', portSet: 'Set it', portSave: 'Save',
    portRange: 'Range 1024–65535. After saving, run the command above on your PC with the same port.',
    portBad: 'Enter a port between 1024 and 65535',
    portSaved: 'Port set to {p} — run on your PC: adb tcpip {p}',
    guideNote: '<b>Restrict once, permanent effect.</b> After a reboot your archives and restrictions stay in force even before you re-authorise — without authorisation you simply cannot read the app list or add new restrictions, so re-authorise whenever convenient (i.e. redo steps 3 and 5).<br>A covering install does not lose the authorisation — the adb grant lives in system state, not in the APK.',
    ok: 'Got it', cancel: 'Cancel', confirm: 'OK',
    battTitle: 'Est. battery health {p}',
    battLevel: 'Level', battSys: 'System status',
    battMax: 'All-time high', battLast: 'Latest learned', battMin: 'All-time low',
    battDesign: 'Design capacity',
    battDesignNote: 'Some models cannot read it or report half on dual-cell batteries — <a href="#" id="lnkBattSet">check here</a> and enter manually to override (clear to restore auto).<br>Pin keep-alive: default 30s after leaving foreground, max 21600s (6h).',
    battDesignSaved: 'Saved: {n} mAh',
    battDesignCleared: 'Cleared — back to auto',
    battDesignBad: 'Enter a value between 1000 and 30000',
    shortcutKeep: 'Pin keep',
    shortcutKeepSaved: 'Pin keep-alive set to {n}s',
    shortcutKeepReset: 'Pin keep-alive reset to default 30s',
    shortcutKeepBad: 'Enter 1–21600 seconds (up to 6h)',
    battDesignLow: 'Detected: design capacity ({d} mAh) is below the measured learned capacity ({m} mAh), so health is capped at 100%. Double-check the spec and re-enter it.',
    battDesignAuto: 'from system',
    battDesignDefault: 'unreadable, estimated',
    battDesignDevice: 'matched by model',
    battDesignUser: 'manual',
    battNote: 'Estimated from a smoothed learned capacity and the design capacity. Historical extremes are for reference only. Check the phone settings for the manufacturer’s health figure.',
    cellTitle: 'Dual-cell calibration', cellCap: 'Learned capacity', cellVolt: 'Power', cellAuto: 'Auto', cellRaw: 'Raw', cellDouble: 'Capacity ×2', cellPack: 'Voltage ×2', cellSave: 'Apply',
    cellHint: 'Convert only per-cell readings. Pack values are protected against doubling. Use the equivalent device capacity in Settings.',
    cellLearned: 'Equivalent capacity · raw {n} mAh ×2', cellVolts: 'Est. pack · {n} V ×2',
    cellUnchanged: 'Using system reading', cellBase: 'Health basis', cellSmooth: 'Smoothed',
    tSaved: 'Saved {n} apps', tCompiling: 'Compiling, please wait',
    tFail: 'Failed: {m}', tCompiled: 'Compiled in {n}s', tReverted: 'Reverted in {n}s',
    tAlready: 'Already AOT-compiled, nothing to do',
    tNotAot: 'Not AOT-compiled, nothing to undo',
    cfmAotTimeout: '"{n}" timed out last time (the system cap is 9.5 min; this app is too big).\nThe default speed-profile is already active, so nothing is broken.\nTry again anyway?',
    tLowMem: 'Only {n}M free — full compilation will almost certainly fail. Close some apps first.',
    tCleared: 'Selection cleared', tConnFail: 'Cannot reach service: {m}', tAdbOff: 'ADB not connected',
    tPerfNoAdb: 'Change unconfirmed. Try again later.',
    tPerfOn: 'Enabled', tPerfOff: 'Disabled',
    tNameOk: 'Name updated, launcher label refreshes shortly', tNameFail: 'Saved, but launcher label could not change',
    tuneTitle: 'Performance tuning',
    tunePerf: 'Performance mode', tunePerfSub: 'Speed and battery life',
    tuneSave: 'Battery saver', tuneSaveSub: 'Limit background activity to extend battery life',
    tuneBal: 'Balanced mode', tuneBalSub: 'Default power/performance trade-off',
    tunePinScreenKeep: 'Pin screen-on keep-alive',
    tunePinScreenKeepSub: 'Keep pinned apps awake while screen is on; start {s}s archive countdown only after screen off',
    tunePinScreenKeepOn: 'Pin screen-on keep-alive enabled (archives {s}s after screen off)',
    tunePinScreenKeepOff: 'Pin screen-on keep-alive disabled (resumes background countdown)',
    tuneClean: 'Clean memory after screen off',
    tuneCleanSub: 'Clear safe background cached processes after screen-off delay (keeps music/nav/push)',
    tuneCleanWait: 'Delay',
    tuneCleanUnit: 'min',
    tuneCleanPreset: '{m}m',
    tuneCleanOn: 'Screen-off memory clean enabled ({m} min delay)',
    tuneCleanOff: 'Screen-off memory clean disabled',
    tuneCleanMinSaved: 'Screen-off clean delay set to {m} min',
    tuneCleanMinReset: 'Delay reset to default 5 min',
    tuneCleanMinBad: 'Enter a value between 1 and 180 minutes',
    tuneGpu: 'GPU tuning', tuneGame: 'Game periodic tuning',
    tuneGpuSub: 'Keep the system default setting',
    tuneGameSub: 'Keep the system default setting',
    tuneFreezer: 'Suspend cached apps (Freezer)',
    tuneFreezerSub: 'Some ROMs forcibly override this setting',
    tuneFreezerSaved: 'Saved — reboot to take effect',
    milletTitle: 'Millet allowlist', milletSub: 'Apps exempt from background limits · {n}',
    edit: 'Edit', save: 'Save',
    rootNote: 'The following need root and are read-only',
    rtName: 'Real-time scheduling', tempLimit: 'Temperature limits', bootMode: 'Default boot mode', governor: 'CPU governor',
    settings: 'Settings', secName: 'App name', secTheme: 'Theme', secLang: 'Language',
    hisTitle: 'Operation history', hisLimitLb: 'Keep entries',
    relayTitle: 'App install & authorization', nameAuto: 'Auto',
    relaySecTitle: 'App authorization',
    relayNote: 'Allow other apps to use MineApp',
    relayEmpty: 'No app authorized yet',
    relayOn: 'Authorized', relayOff: 'Authorization removed', relayFail: 'Authorization failed',
    relayNoSig: 'Cannot read this app\'s signature, authorization refused',
    apkInstTitle: 'Install local APK via ADB',
    apkInstDesc: 'Pick a local .apk or .apk.1 file to install directly via ADB, bypassing ROM sideload restrictions.',
    apkPickBtn: 'Choose file (.apk / .apk.1)',
    apkPicking: 'Opening file picker…',
    apkReading: 'Validating package…',
    apkInstalling: 'Installing via ADB…',
    apkOk: 'Installed successfully',
    apkOkCd: 'Installed successfully (clears in {s}s)',
    apkOkSelf: 'Installed — app will restart',
    apkShareBusy: 'Extracting APK…',
    apkShareOk: 'Extracted {n} ({s})',
    apkShareSplitOk: 'Split APK ({c} parts) packed as {n} ({s})',
    apkShareNotFound: 'Package APK file not found',
    apkShareUnreadable: 'Cannot read this app\'s APK path',
    apkShareFail: 'Failed to extract or share APK',
    bkTitle: 'Archive & restrict list backup',
    bkDesc: 'Save the archived and restricted apps shown on Home. On import, choose whether to apply standard limits to apps without a complete record.',
    bkDirLb: 'Save to',
    bkDirChange: 'Change',
    bkDirReset: 'Default',
    bkSave: 'Back up',
    bkShare: 'Share',
    bkImport: 'Import',
    bkSaving: 'Saving backup…',
    bkSharing: 'Preparing share…',
    bkPicking: 'Opening file picker…',
    bkRestoring: 'Restoring list…',
    bkCountFmt: 'Archived {a} · Restricted {r}',
    bkNeedList: 'App list is not ready — connect ADB and refresh first',
    bkEmptyList: 'No archived or restricted apps to back up',
    bkSaveOk: 'Backup saved (Archived {a} · Restricted {r})',
    bkSaveFail: 'Failed to save backup — check folder permission or reset to Downloads',
    bkDirUpdated: 'Save folder updated: {d}',
    bkDirResetOk: 'Reset to default folder: Download/MineApp',
    bkShareOk: 'Backup ready — opening system share',
    bkShareFail: 'Failed to share backup list',
    bkBadFile: 'Selected file is not a valid MineApp backup JSON',
    bkTooLarge: 'File is too large to be a valid MineApp backup',
    bkConfirmTitle: 'Restore backup list',
    bkConfirmBody: 'File: {f}{meta}\n\n• Archive: {ta} total → {na} to apply ({ea} already · {ma} not installed)\n• Restrict: {tr} total → {nr} to apply ({er} already · {mr} not installed){warn}',
    bkRedlineWarn: '\n\n⚠️ Warning: {u} critical system redline package(s) are queued to archive. Verify this backup is from this device.',
    bkRestoreGo: 'Restore now',
    bkNothingToDo: 'All apps in this backup are already applied or not installed here',
    bkRestoreDone: 'Restored: {fa} archived, {ra} restricted',
    bkRestoreFailPart: 'Restored: {fa} archived ({ff} failed), {ra} restricted ({rf} failed)',
    bkRestoreOffline: 'ADB / shell channel is disconnected — connect first',
    bkRestoreFail: 'Restore failed — check ADB connection and retry',
    apkErrOffline: 'ADB / shell channel is disconnected — connect first',
    apkErrUnauth: 'Local ADB is unauthorized — allow debugging first',
    apkErrBusy: 'Another installation is already running',
    apkErrPicker: 'Could not open the system file picker',
    apkErrExt: 'Only .apk and .apk.1 package files are supported',
    apkErrNotApk: 'Not a valid Android APK (corrupted or missing AndroidManifest.xml)',
    apkErrRead: 'Failed to read the selected file',
    apkErrStage: 'Failed to stage APK to /data/local/tmp',
    apkErrRestricted: 'Blocked by ROM: enable "Install via USB" in Developer options and retry',
    apkErrDowngrade: 'A newer version is already installed — uninstall it first',
    apkErrIncompat: 'Signature mismatch with installed app — uninstall it first',
    apkErrAbi: 'APK native architecture (ABI) is incompatible with this device',
    apkErrStorage: 'Not enough storage space to install',
    apkErrSdk: 'APK Android SDK version is incompatible with this device',
    apkErrTestOnly: 'This APK is marked testOnly and rejected by pm install',
    apkErrInvalid: 'Failed to parse APK — file may be damaged or incomplete',
    apkErrDenied: 'Install permission denied by the current shell channel',
    apkErrTimeout: 'Install timed out or a system prompt was missed',
    apkErrGeneric: 'Installation failed',
    hisLimitNote: '0=off, max 10000',
    hisEmpty: 'No operations recorded yet', hisClear: 'Clear',
    hisClearAsk: 'Clear all operation history? This cannot be undone.',
    op_freeze: 'Archived', op_unfreeze: 'Restored', op_shortcut: 'Shortcut', op_restrict: 'Restricted', op_unrestrict: 'Unrestricted',
    themeAuto: 'Auto', themeLight: 'Light', themeDark: 'Dark',
    langAuto: 'Auto', langZh: '中文', langEn: 'English',
    perfTip: 'Performance',
    perfNote: '<b>Give foreground tasks room to run and limit background activity.</b> The system adjusts CPU speed as demand changes. In the app list, restrict apps that don’t need to stay active to reduce background wakeups, network use and refreshes.',
    secTip: 'Hints', tipHelp: 'Controls whether the little ⓘ hints are shown in the UI.',
    keepCard: 'Card',
    aotKeep: 'Keep AOT', aotOn: 'AOT keep enabled', aotOff: 'AOT keep disabled',
    aotPending: 'Pending ', aotDone: 'Kept ',
    keepNote: 'Measured background power use is too low to register, while the recents card makes the app easier to kill — enable it only if needed. We recommend allowing <a href="#" id="lnkNotif">notifications</a> and <a href="#" id="lnkAuto">autostart</a>, and setting <a href="#" id="lnkPower">battery saver to "no restrictions"</a> so the app is not killed.<br>Keep AOT: 2–5 AM screen-off &amp; full charge, recompiles updated apps.',
    keepHidden: 'Recents card hidden', keepShown: 'Recents card shown',
    keepFail: 'The system refused this setting',
    extRepo: 'GitHub · GPL-3.0', extFund: 'Sponsor',
    updCheck: 'Check',
    updCurrent: 'v {v}', updLatest: 'Up to date ({v})',
    updLatestShort: 'Up to date', updNewShort: 'v {v} found',
    updFailShort: 'Check failed', updCheckingShort: 'Checking', updRestart: 'Will restart',
    updNew: 'New version {v} available', updOpen: 'Get it',
    updPermNote: 'Feedback QQ group: 106752430',
    updInstall: 'Update', updFinishing: 'Installing', updDone: 'Done',
    updInstallDone: 'Installed — the app will restart', updInstallFail: 'In-app install failed — opening the browser instead',
    updNeedAllow: 'System installer opened — tap Allow to finish',
    updOpenIt: 'Installed — open it from the launcher',
    updFail: 'Check failed — network problem?',
    updAuto: 'Auto-check daily',
    updAutoOn: 'Auto-check enabled', updAutoOff: 'Auto-check disabled',
    logSharing: 'Exporting app log…', logShareFail: 'Failed to export log: {m}',
    extLicense: 'GPL-3.0 — closed-source redistribution is prohibited. For commercial licensing, open an issue.',
    sfU: 'Critical', sfE: 'Caution', sfA: 'Advanced', sfR: 'Safe',
    sfTitleU: 'Critical System Redline (Do Not Archive)',
    sfTitleE: 'Use Caution',
    sfTitleA: 'Advanced Trim Candidate',
    sfTitleR: 'Recommended Safe to Manage',
    sfAdvU: 'Advice: Leave untouched. Freezing this package can cause a black screen, bootloop, lost connectivity, or broken ADB.',
    sfAdvE: 'Advice: Keep if you use the feature. Prefer Restrict over Archive first and observe behavior.',
    sfAdvA: 'Advice: Safe to Restrict or Archive if you do not use this feature; reversible anytime.',
    sfAdvR: 'Advice: Typically preinstalled/bloat/telemetry or optional service; safe to Restrict or Archive.',
    sfSrcHome: 'Source: Live device guard (active Home launcher)',
    sfSrcIme: 'Source: Live device guard (active default IME)',
    sfSrcBuiltin: 'Source: Built-in anti-brick redlines (offline)',
    sfSrcDict: 'Source: Optional offline DB (UAD-ng / TelemetryCleaner)',
    sfSrcWebDaily: 'Source: Public web information',
    sfSrcUad: 'Source: UAD-ng public DB',
    sfSrcTelemetry: 'Source: TelemetryCleaner public DB',
    sfSrcUnicanta: 'Source: unicanta public DB',
    sfSrcCurated: 'Source: MineApp curated rule',
    sfSrcEx: 'Source: MineApp Exclusive verified feedback (online lookup, package name only)',
    sfSrcUnknown: 'Source: Not yet listed',
    sfSrcTail: '. Reference only — improper ADB management risks data loss; verify carefully before proceeding.',
    sfExTag: 'MineApp Exclusive',
    sfRefBadge: '(Reference only)',
    sfEmpty: 'No detailed description available.',
    sfUnlistedTitle: 'Unlisted Package',
    sfUnlistedDesc: 'Not yet listed in the safety DB. If you know what this package does, feedback is welcome.',
    sfFbBtn: 'Feedback', sfFbTitle: 'Report Package Info',
    sfFbLvLabel: 'Suggested level (optional):',
    sfFbPh: 'What breaks or works fine after disabling/archiving this package?',
    sfFbNote: 'Sent to feedback.mineapp.download with package name, device/ROM type, and your note only (no personal data).',
    sfFbSubmit: 'Submit', sfFbSending: 'Sending…',
    sfFbShort: 'Please enter at least 2 characters describing the impact',
    sfFbOk: 'Thanks! Feedback submitted to MineApp',
    sfFbLimit: 'Too many submissions — please wait a moment',
    sfFbFail: 'Submission failed: {m}',
    rulesTitle: 'Rules & Perms', rulesSearchPh: 'Search package or description',
    optTab:'Optimize', rulesTabRules: 'Rules', rulesTabPerms: 'Perms',
    rulesAll: 'All', rulesEmpty: 'No matching rules', rulesMore: 'Scroll for more…',
    rulesSrcHome: 'Home', rulesSrcIme: 'IME', rulesSrcBuiltin: 'Built-in', rulesSrcDict: 'DB',
    rulesSrcWebDaily: 'Public web', rulesSrcUad: 'UAD-ng', rulesSrcTelemetry: 'TelemetryCleaner',
    rulesSrcUnicanta: 'unicanta', rulesSrcCurated: 'MineApp',
    permsSearchPh: 'Search app, package, or permission', permsLoading: 'Reading Android AppOps activity timeline…',
    permsEmpty: 'No matching activity records', permsSumFmt: '{n} recent events · newest first (zero background cost)',
    permsCatAll: 'All', permsCatBgAct: 'Background', permsCatRej: 'Blocked', permsCatWake: 'Wake / BG',
    permsCatLoc: 'Location', permsCatClip: 'Clipboard', permsCatAv: 'Cam / Mic', permsCatOverlay: 'Overlay',
    permsEvRej: 'Blocked', permsStFg: 'Fg', permsStFgsvc: 'Fg Svc', permsStBg: 'Bg', permsStCch: 'Cached Bg', permsStPers: 'Persistent',
    permsAgoFmt: '{t} ago',
    safeAuto: 'Auto-check weekly',
    safeAutoOn: 'Weekly rule auto-update enabled', safeAutoOff: 'Weekly rule auto-update disabled',
    safeShowTags: 'Show tags',
    safeShowTagsOn: 'Rule badges shown on main list', safeShowTagsOff: 'Rule badges hidden on main list',
    safeDownload: 'Download', safeUpdate: 'Update',
    safeSyncing: 'Downloading…', safeClear: 'Clear',
    safeNote: 'Built-in critical redlines work offline. The optional download is pruned to packages installed on this device; the displayed count and size are the local pruned result. Reference only — improper ADB management risks data loss.',
    safeStateBuiltin: 'Built-in redlines only ({n})',
    safeStatePub: 'Local {n} public rules',
    safeStateEx: '{ex} MineApp Exclusive',
    safeExOffline: 'Exclusive feedback needs network',
    safeSyncOk: 'Safety DB updated: {n} local public rules · {ex} Exclusive ({kb} KB)',
    safeSyncSame: 'Safety DB up to date: {n} local public rules · {ex} Exclusive',
    safeSyncVersionOld: 'Your app version is too old. Update to the latest version first.',
    safeSyncFail: 'Safety DB download failed: {m}',
    safeSyncNone: 'The DB downloaded, but no installed package matched; the existing offline DB was left unchanged',
    safeSyncIncomplete: 'The installed-app list is incomplete; the existing DB was kept. Connect ADB and retry.',
    safeCleared: 'Offline Safety DB cleared; built-in redlines remain active',
    sfWarnArchTitle: 'Anti-Brick Safety Warning',
    sfWarnRestTitle: 'Critical Component Notice',
    sfWarnIntro: 'Your selection includes critical or high-risk system packages. Archiving them may cause a bootloop or break core functions:',
    sfWarnRestIntro: 'Your selection includes critical system components. Restricting them may disrupt core services or ADB:',
    sfWarnMore: '… and {n} more',
    sfWarnSkip: 'Skip risky items, archive the other {n} (recommended)',
    sfWarnSkipRest: 'Skip critical items, restrict the other {n} (recommended)',
    sfWarnForce: 'Archive all anyway (at my own risk)',
    sfWarnForceRest: 'Restrict all anyway (at my own risk)',
    sfWarnCancelSafe: 'Cancel (recommended)',
    opsBtn: 'Perms',
    opsTitle: 'Background Ops & Activity',
    opsLoading: 'Reading Android AppOps…',
    opsSecBg: 'Background & Wake Controls',
    opsSecPriv: 'Recent Sensitive Access (Read-only Audit)',
    opsNote: 'Read on demand from Android AppOps — zero background monitoring.',
    opsNever: 'No recent activity',
    opsAccess: 'Used {t} ago',
    opsReject: 'Blocked {t} ago',
    opsDur: 'dur {d}',
    opsAllow: 'Allow', opsDeny: 'Ignore', opsFg: 'Fg only', opsDefault: 'Default',
    opsSetOk: '{op} set to {m}',
    opsSetFail: 'Failed to update op: {m}',
    opsCritWarn: 'Critical system component: disabling background ops may break core functions or ADB.',
    op_RUN_IN_BACKGROUND: 'Run in background',
    op_RUN_ANY_IN_BACKGROUND: 'Run any in background',
    op_WAKE_LOCK: 'Wake lock',
    op_START_FOREGROUND: 'Start foreground service',
    op_SCHEDULE_EXACT_ALARM: 'Exact alarm wakeup',
    op_COARSE_LOCATION: 'Coarse location',
    op_FINE_LOCATION: 'Fine location',
    op_READ_CLIPBOARD: 'Read clipboard',
    op_CAMERA: 'Camera',
    op_RECORD_AUDIO: 'Microphone',
    op_SYSTEM_ALERT_WINDOW: 'Display over apps',
    pwrTitle: 'Live Power', pwrCharging: 'Charging', pwrDischarging: 'Discharging', pwrFull: 'Full',
    pwrChgShort: 'Chg', pwrDisShort: 'Use', pwrFullShort: 'Full',
    pwrRefresh: 'Refresh', pwrUnsupported: 'Current sensor unavailable',
    pwrRankBtn: 'App Power Drain Ranking',
    pwrRankTitle: 'App Power Drain Ranking',
    pwrRankLoading: 'Reading Android batterystats…',
    pwrRankSub: 'Since last full charge · Total est. {t} mAh (Screen {s} mAh)',
    pwrRankEmpty: 'No per-app power drain data yet.',
    pwrRankNote: 'Tap any app to filter it in the main list. Read on demand from batterystats with zero background sampling.',
    pwrDualNote: 'Power is estimated at the battery. Device load and conversion losses affect the reading. Charger output can differ.',
    riskTitle: 'Before you start',
    riskBody: 'This app drives system commands directly through ADB and is genuinely powerful. Do not freeze or restrict components the system depends on (Clock, launcher, keyboard, …) — alarms, the home screen and incoming calls can break, among other things.',
    riskLink: 'Read the full usage notes →',
    riskFoot: 'Continued use means accepting responsibility for any risk caused by misuse.',
    riskAgree: 'Agree and continue', riskQuit: 'Quit',
    secIcon: 'App icon', listPics: 'Show icons in app list', iconExpand: 'More', iconCollapse: 'Less', loading: 'Loading…',
    secAgo: 's ago', minAgo: 'm ago', locating: 'Looking for app (tap to stop)',
    locFound: 'Found {n}', locNotFound: 'Not found: {n}',
    idxTitle: 'App lookup index', idxStart: 'Start', idxRunning: 'Working…',
    a11yKeep: 'Keep A11y', a11yKeepOn: 'Enabled: auto-maintain Accessibility when ADB is active', a11yKeepOff: 'Disabled: prompt for Accessibility each time when needed',
    idxA11yManualTitle: 'Accessibility permission needed',
    idxA11yManualBody: '"Keep A11y" is off, so this app will not enable Accessibility automatically. Tap below to grant once via ADB, or enable it manually in Settings.',
    a11yGrantAdb: 'Grant via ADB',
    a11yGranting: 'Granting accessibility via ADB…',
    a11yGrantOk: 'Accessibility granted via ADB, continuing…',
    a11yGrantFail: 'ADB auto-grant did not take effect (restricted on some Android 15+ ROMs). Tap "Open app info" to allow restricted settings first.',
    a11yOpenAppInfo: 'Open app info (restricted settings)',
    a11yRestrictedTip: 'If greyed out / blocked (e.g. Lenovo ZUI / stock Android 13–15+): tap "Open app info" → top-right ⋮ (or bottom on Android 15+) → enable "Allow restricted settings", then retry.',
    chanTitle: 'Execution channel',
    bootRecTitle: 'Auto-recover ADB on reboot',
    bootRecNote: '<b style="color:var(--green)">Recommended</b> · Auto-restore on WLAN',
    bootRecOsBugNote: 'Android 11/12 OS bug clears WLAN trust on reboot; tap Allow once to finish restore',
    bootRecReady: 'Ready', bootRecNotReady: 'Not ready',
    bootRecUntrusted: 'Trust WLAN once',
    bootRecBlockedHint: 'This ROM blocks writing wireless ADB settings; auto-recovery is unavailable',
    bootRecNeedPermHint: 'Not ready: keep a debugging channel connected so permission can be granted automatically',
    bootRecGuidePair: 'Auto-recover ADB is "Not ready" yet: please complete a one-time wireless pairing in "Wireless ADB" mode first.\n\nYou can switch back to Shizuku or another channel afterwards — local ADB 5555 will still auto-recover on reboot over trusted WLAN.\n\nSwitch to "Wireless ADB" and start pairing now?',
    bootRecOn: 'Boot auto-recovery enabled', bootRecOff: 'Boot auto-recovery disabled',
    rebootBtn: 'Reboot',
    rebootAsk: 'Reboot the phone now?\nLocal ADB recovery will be attempted. If Android requires approval, restore manually on trusted Wi-Fi.',
    rebootAskUnready: 'Reboot the phone now?\nBoot auto-recovery is not ready yet (requires wireless pairing + permission), so you will need to re-authorize ADB after reboot.',
    rebootNoAdb: 'ADB is not connected — cannot reboot from the app',
    rebooting: 'Rebooting device…',
    rebootFail: 'Reboot command failed',
    szAsk: 'Grant', szOk: 'Shizuku granted', szNoPerm: 'Shizuku not granted',
    szNotRunning: 'Shizuku is not running — open the Shizuku app and start it via wireless debugging or root',
    szAskFail: 'Permission request failed; make sure Shizuku is running and retry',
    szGranted: 'Shizuku permission granted', szWait: 'Tap Allow in the Shizuku dialog',
    idxHintNone: 'No app index yet — lookups will be slow. <b>Tap to build</b>',
    idxHintOff: 'Don\'t show again',
    safeHintNone: 'Full app safety rules (~1.7 MB) not downloaded — built-in redlines only. <b>Download</b>',
    idxReadFailed: 'No home screen icons were readable. Check that your home screen has icons or enable MineApp Accessibility and try again.',
    idxDisconnected: 'The debug channel is disconnected. Enable MineApp Accessibility or connect a management channel before using classic mode.',
    idxProbeFailed: 'Input access could not be verified. Check the connection or use Accessibility.',
    idxBridgeErr: 'Bridge method not exposed: {m} (stale or broken build — please open an issue)',
    idxA11yTitle: 'Accessibility could not be auto-enabled',
    idxA11yBody: 'Turn on MineApp Accessibility in Settings or use an available option below.',
    idxClassic: 'Classic mode',
    idxOpenA11y: 'Enable accessibility',
    idxClassicOff: 'Classic mode unavailable: this system blocks synthetic input',
    injectTitle: 'Enable "USB debugging (Security settings)"',
    injectText: 'Allow modifying permissions or simulating taps over USB',
    injectBody: 'The system blocked simulated taps, so app lookup cannot continue. In Developer options, enable "USB debugging (Security settings)" — its description reads "allow modifying permissions or simulating taps over USB"; do not confuse it with the plain "USB debugging" above it. Reboot the phone (the switch only takes effect after a reboot), then tap Start again.',
    idxHintPartial: 'Index is incomplete — some apps have no locate button. <b>Tap to resume</b>',
    locAskTitle: 'No location index yet',
    locAskBody: 'A direct lookup walks every page and opens every folder — it can take tens of seconds. Building the index first records where every app lives, so later lookups are near-instant.\nIndexing takes a few minutes; you can interrupt it any time and resume later. Building it first is recommended.',
    locAskInit: 'Build index first', locAskDirect: 'Look up directly',
    locStaleTitle: 'Location index is stale',
    locStaleBody: 'The desktop changed since the index was built, so a lookup may fall back to walking every page — that can take tens of seconds.\nRebuilding takes a few minutes and makes later lookups near-instant.',
    locSlowTip: 'No usable index — walking every page, this may take tens of seconds. Build the index in Settings for faster lookups.',
    locWaitRefresh: 'Refreshing the list — locating right after',
    idxNote: 'Indexes where each app lives on your home screen for app lookup — interrupt any time and resume later. The accessibility path is faster. <b id="idxAt" style="color:var(--ink2);font-weight:600"></b>',
    idxAgeMin: 'Last built {n} min ago', idxAgeHour: 'Last built {n} h ago', idxAgeDay: 'Last built {n} days ago',
    idxDone: 'Index complete — {n} apps', idxPaused: 'Paused — tap Start to resume', idxFail: 'Failed to build the index — please open an issue with your device and launcher',
    perfPausedTitle: 'The system keeps turning performance mode off',
    perfPausedBody: 'It was switched off {n} times in the last minute ({when}).\n'
      + 'Auto-maintenance is paused so the app stops fighting the system.\n'
      + 'Check battery level and temperature.\n'
      + 'Turning performance mode on again resumes auto-maintenance.',
    icSq: 'Blocks', icCl: 'Clover', icG: 'Green', icY: 'Gold', icK: 'Black',
    tIconOk: 'Icon changed; the launcher may take a few seconds', tIconFail: 'Failed to change icon',
    tBusy: 'Working, please wait',
    tNoArchivable: 'None of the selected apps can be archived',
    tNoArchived: 'None of the selected apps is archived',
    tNoIconShortcut: 'Selected apps have no home-screen icon',
    tShortcutSkip: ' ({n} without icon skipped)',
    cfmShortcutPerm: 'Shortcut creation was blocked by the system. Please enable the "Home screen shortcuts" permission for Mine App.\n\nOpen app permission settings now?',
    tPickRestrict: 'Select apps to restrict first',
    tPickUnrestrict: 'Select apps to unrestrict first',
    cfmArchive: 'Archive {n} selected apps?\n\nMost personal apps keep all your data and stay signed in after you restore them. Some system apps may ask you to sign in again.',
    cfmRestrict: 'Restrict {n} apps? Background services, wake locks and alerts may be affected.',
    cfmUnrestrict: 'Restore recorded settings for {n} apps? Pre-existing, unknown or conflicting settings are preserved.',
    cfmRelease: 'Restore {n} apps?',
    running: 'Working on {n}…',
    tDone: '{w}: {ok} succeeded',
    tDoneFail: ', {n} failed',
    tRunFail: '{w} failed: {m}',
    tUnknown: 'unknown error',
    tAdbNoRun: 'ADB not connected, nothing was executed',
  }
};

var langMode = (function(){
  var v = localStorage.getItem('lang');
  return (v === 'zh' || v === 'en') ? v : 'auto';
})();

function lang(){
  if (langMode === 'zh' || langMode === 'en') return langMode;
  var n = (navigator.language || 'zh').toLowerCase();
  return n.indexOf('zh') === 0 ? 'zh' : 'en';
}

function T(k){
  var d = I18N[lang()] || I18N.zh;
  var v = d[k];
  if (v == null) v = I18N.zh[k];
  return v == null ? k : v;
}

/* 占位替换：T2('statArch', {a: 3, r: 5}) */
function T2(k, o){
  var s = T(k);
  for (var p in o) if (o.hasOwnProperty(p)) s = s.split('{' + p + '}').join(o[p]);
  return s;
}

function applyLang(){
  document.documentElement.lang = (lang() === 'en' ? 'en' : 'zh-CN');
  var els = document.querySelectorAll('[data-t]');
  for (var i = 0; i < els.length; i++) {
    // 默认用 textContent（安全，不会被当成 HTML）；需要换行/加粗的文案标 data-html
    var k = els[i].getAttribute('data-t');
    // 公告拉到后标记 data-notice，语言切换时不覆盖（否则退回 QQ 群文案）
    if (els[i].getAttribute('data-notice') === '1') continue;
    if (els[i].hasAttribute('data-html')) els[i].innerHTML = T(k);
    else els[i].textContent = T(k);
  }
  var bt = document.getElementById('btnTune');
  if (bt) bt.innerHTML = T('perfTip') + ' <i class="tip-i">ⓘ</i>';
  if(perfBox)perfBox.setAttribute('aria-label',T('perfTip'));
  var ph = document.querySelectorAll('[data-tp]');
  for (var j = 0; j < ph.length; j++) ph[j].setAttribute('placeholder', T(ph[j].getAttribute('data-tp')));
  // 说明文字是 innerHTML 重写的，里面的「上次完成」占位会被清空 —— 补回去
  if (typeof updateIdxAt === 'function') updateIdxAt();
  applyExtLinks();
  // 「当前版本 / 已是最新 / 发现新版本」是动态文案，data-t 覆盖不到，需要单独重绘
  if (typeof renderUpdState === 'function') renderUpdState();
  // 「归档 / 建标」按钮会随勾选状态切换文案，切语言后同步重绘
  if (typeof updateActions === 'function') updateActions();
}

/* 设置页的 GitHub / 打赏链接：
   GitHub 仓库链接跟着界面语言走（中文 → 仓库首页；英文 → README.en.md）；
   「打赏」默认跳转官网独立打赏页 sponsor.html（聚合微信/支付宝收款码与 GitHub Sponsors），
   避免部分用户网络环境打不开 GitHub，且首屏零滚动直达二维码。 */
var GH = 'https://github.com/henry-97/MineApp';
var SITE_SPONSOR = 'https://www.mineapp.download/sponsor.html';
function applyExtLinks(){
  var en = (lang() === 'en');
  var repo = document.getElementById('lnkRepo');
  var fund = document.getElementById('lnkFund');
  if (repo){
    repo.textContent = T('extRepo');
    repo.setAttribute('href', en ? (GH + '/blob/main/README.en.md') : GH);
  }
  if (fund){
    fund.textContent = T('extFund');
    fund.setAttribute('href', SITE_SPONSOR);
  }
}

/* ---------- 名称与主题（设置页） ---------- */
var APP_NAMES = { manager: '应用管理器', mine: 'Mine App' };
/* 「自动」档固定用哪套名称：'en' = 英文名，'zh' = 中文名。
   🔴 发布时改这一处即可 —— gen_assets.py 会把它同步成 Java 常量 BuildCfg.AUTO_LANG，
      桌面名称和界面标题永远一致，不会出现一边中文一边英文。 */
var AUTO_LANG = 'en';
var appName = (function(){
  var v = localStorage.getItem('appName');
  if (v === 'zh' || v === 'en' || v === 'auto') return v;
  if (v === 'manager') return 'zh';      // 旧版本存的是名称键，迁移成语言键
  if (v === 'mine') return 'en';
  return 'auto';
})();
var themeMode = (function(){
  var t = localStorage.getItem('theme');
  return (t === 'light' || t === 'dark') ? t : 'auto';
})();

/* 六套桌面图标（顺序与 tools/gen_icon.py 一致），名称沿用它的 shape_color 命名 */
var ICONS = ['sq_g', 'sq_y', 'sq_k', 'cl_g', 'cl_y', 'cl_k'];
var iconKey = (function(){
  var k = localStorage.getItem('iconKey');
  return ICONS.indexOf(k) >= 0 ? k : 'sq_g';
})();
/* 三处 ⓘ 提示是否显示 */
var showTip = localStorage.getItem('showTip') !== '0';
/* 只有装进 APK 才有 Java 桥；Termux 版没有，图标选择器就不显示 */
var HAS_BRIDGE = (typeof Bridge !== 'undefined');

var lastFrozen = 0, lastRestricted = 0;
function updateStat(){
  var el = document.getElementById('stat');
  if (!el) return;
  el.textContent = !adbOk ? T('adbOff') : T2('statArch', {a: lastFrozen, r: lastRestricted});
}

/* 语言选择 → 实际用哪套名称：auto 跟随系统语言 */
function nameMode(){
  if (appName === 'zh') return 'manager';
  if (appName === 'en') return 'mine';
  return AUTO_LANG === 'zh' ? 'manager' : 'mine';   // 自动 = 发布时定的那个
}

function applyName(){
  var el = document.getElementById('appNameTx') || document.getElementById('appTitle');
  if (el) el.textContent = APP_NAMES[nameMode()] || 'Mine App';
}

function applyTip(){
  document.body.classList.toggle('no-info', !showTip);
}

function iconLabel(k){
  var p = k.split('_');
  return T(p[0] === 'cl' ? 'icCl' : 'icSq') + '·' + T('ic' + p[1].toUpperCase());
}

/* 图标网格默认全部折叠（一个都不铺），点「展开」才列出 6 个。
   早先默认露 3 个，设置页光图标就占掉两行，而绝大多数人装完就不会再改。
   注意：不要按「当前选中的排在后面」自动展开 —— 那会让每次进来都是展开态，
   与「默认折叠」矛盾。 */
var ICON_FOLD = 0;
var iconExpanded = false;

var ICON_BG = { g: '#0f6e56', y: '#b8862f', k: '#171716' };

function renderIcons(){
  var g = document.getElementById('iconGrid');
  if (!g) return;
  if (!HAS_BRIDGE) { g.style.display = 'none'; return; }   // Termux 版没有 Java 桥
  var n = iconExpanded ? ICONS.length : Math.min(ICON_FOLD, ICONS.length);
  var h = '';
  for (var i = 0; i < n; i++){
    var k = ICONS[i], p = k.split('_');
    h += '<div class="icon-cell' + (k === iconKey ? ' on' : '') + '" data-icon="' + k + '">'
       + '<img src="icon-' + p[0] + '.webp" style="background:' + ICON_BG[p[1]] + '" alt="">'
       + '<span>' + iconLabel(k) + '</span></div>';
  }
  g.innerHTML = h;
  // 折叠时连空容器的高度一起省掉（CSS 默认是 grid，展开时必须还原成空串）
  g.style.display = n ? '' : 'none';
  var t = document.getElementById('iconToggle');
  if (t) t.textContent = iconExpanded ? T('iconCollapse') : T('iconExpand');
}

var _mqDark = (window.matchMedia ? window.matchMedia('(prefers-color-scheme: dark)') : null);
var sysNight = null;

function isSysDark(){
  if (sysNight !== null) return sysNight;
  try {
    if (typeof Bridge !== 'undefined' && typeof Bridge.sysnight === 'function'){
      return Bridge.sysnight() === 1;
    }
  } catch (e) { }
  return !!(_mqDark && _mqDark.matches);
}

function applyTheme(){
  var dark = themeMode === 'dark'
    || (themeMode === 'auto' && isSysDark());
  document.documentElement.classList.toggle('dark', dark);
  // 系统状态栏 / 手势条跟着一起翻。只改页面不管栏的话，深色界面顶上会
  // 一直顶一条浅色状态栏，沉浸感全无（两个版本以前都是这样）。
  try {
    fetch('/api/setnight', {method:'POST', headers:{'Content-Type':'application/json'},
                            body: JSON.stringify({dark: dark ? 1 : 0})})
      .catch(function(){});
  } catch (e) { }
}

/* 原生层实时推送系统深浅切换（覆盖澎湃 OS / MIUI / ColorOS 等 ROM 的 WebView 媒体查询失效场景） */
window.__onSysNight = function(n){
  sysNight = !!n;
  if (themeMode === 'auto') applyTheme();
};

/* 「跟随系统」时用户在系统设置里切了深色，页面和状态栏要立刻跟上 */
if (_mqDark) {
  var _onSchemeChange = function(){ if (themeMode === 'auto') applyTheme(); };
  if (_mqDark.addEventListener) _mqDark.addEventListener('change', _onSchemeChange);
  else if (_mqDark.addListener) _mqDark.addListener(_onSchemeChange);
}

/* 无障碍读取通道：只显示状态 + 一个跳转按钮，开关本身必须用户去系统设置里打开 */
/* 配对记录和当前管理连接分别判断。切回本机 ADB 后仍可保留无线配对。 */
var chanSeq=0, chanSwitch='', pairStarting=false, wifiRetry=false, wifiConnecting=false;
var lastChan = null;   // 最近一次 /api/chanstate
var lastSz = null;     // 最近一次 /api/shizukustate

function paintChanRow(){
  if (!lastChan) return;
  var cur = lastChan.chan || 'adb';
  var name = {root: 'Root', shizuku: 'Shizuku', adb: 'ADB', wifi: policyText('无线 ADB','Wireless ADB')};
  var lb = document.getElementById('chanState');
  if (lb) lb.textContent = name[cur] || cur;

  var text = '', color = 'var(--ink3)', actText = '', actFn = null;
  var tx=policyText, live=lastChan.transport;
  if (pairStarting || lastChan.pairActive || bootPoll){
    text=tx('配对中…','Pairing…');
  } else if (live==='switching' && (cur==='wifi'||cur==='adb')){
    text=tx('切换至本机…','Switching…');
  } else if (chanSwitch || (wifiConnecting && cur==='wifi' && !live)){
    text=tx('连接中…','Connecting…');
  } else if (cur === 'wifi'){
    if (live==='wifi'){
      text=tx('已连接','Connected'); color='var(--green)';
    } else if (!lastChan.paired){
      text=tx('未配对','Not paired'); actText=tx('配对','Pair'); actFn=startPairing;
    } else if (live==='adb'){
      text=tx('已配对 · 本机连接','Paired · Local ADB'); color='var(--green)';
    } else {
      text=tx('已配对 · 未连接','Paired · Offline');
      actText=wifiRetry?tx('重新配对','Pair again'):tx('重连','Retry');
      actFn=wifiRetry?startPairing:function(){switchChan('wifi');};
    }
  } else if (cur==='adb' && lastChan.paired){
    text=live==='adb'?tx('无线已配对 · 本机已连接','Paired · Local ADB'):
      live==='wifi'?tx('无线已连接','Wireless connected'):tx('无线已配对','Wireless paired');
    if(live)color='var(--green)';
  } else if (cur === 'shizuku'){
    var g = !!(lastSz && lastSz.granted);
    var u = !!(lastSz && lastSz.usable);
    if (g && !u){
      // 授权登记还在、但命令起不来（撤销后 checkSelfPermission 仍可能回 GRANTED）
      text = 'Shizuku 授权失效'; actText = T('szAsk'); actFn = askShizuku;
    } else {
      text = g ? T('szOk') : T('szNoPerm');
      color = g ? 'var(--green)' : 'var(--ink3)';
      if (!g){ actText = T('szAsk'); actFn = askShizuku; }
    }
  }

  var sp = document.getElementById('szState');
  if (sp){ sp.textContent = text; sp.style.color = color; }
  var act = document.getElementById('chanAct');
  if (act){
    if (actText){ act.style.display = ''; act.textContent = actText; act.onclick = actFn; }
    else { act.style.display = 'none'; act.onclick = null; }
  }
}

/* 启动无线 ADB 配对：代点系统设置 → 读 6 位码 → SPAKE2 → 发现连接端口 → 切 TLS。
   成功与否由 AutoPair 在后台推进，这里只负责发起 + 轮询刷新状态。 */
function startPairing(){
  if (pairStarting || bootPoll || chanSwitch) return;
  pairStarting=true; paintChanRow();
  fetch('/api/wirelessPair',{method:'POST'}).then(function(r){return r.json();}).then(function(j){
    pairStarting=false;
    if(j&&j.ok){
      wifiRetry=false;
      watchPair();paintChanRow();
      toast(policyText('已开始配对，请按屏幕提示完成','Follow the pairing instructions'));
      return;
    }
    paintChanRow();
    var err=j&&j.error;
    if(err==='pair_busy'){renderChan();return;}
    if (err === 'wifi_off'){
      toast(T('bannerWifiOffToast'), 6000);
      fetch('/api/wifisettings', {method:'POST'});
      return false;
    }
    if (err === 'a11y_off'){
      openA11yForPairing();
      return false;
    }
    toast(T('connFail'));
  }).catch(function(){pairStarting=false;paintChanRow();toast(T('connFail'));});
}

function renderChan(){
  var row = document.getElementById('chanRow');
  if (!row) return Promise.resolve(null);
  var seq=++chanSeq;
  return fetch('/api/chanstate', {method:'POST'})
    .then(function(r){ return r.json(); })
    .then(function(d){
      if(seq!==chanSeq||!d||!d.ok)return null;
      if(d.transport||d.chan!=='wifi'||!d.paired)wifiRetry=false;
      if(d.pairActive&&!bootPoll)watchPair();
      row.style.display = 'flex';
      var box = document.getElementById('chanBtns');
      if (!box) return null;
      box.style.display = 'flex';
      box.innerHTML = '';
      lastChan = d;
      // 经典版只有「ADB / 无线 ADB」两条通道；多通道版再加 Shizuku / Root。
      // 「无线 ADB」= TLS（_adb-tls-connect），不需要 USB；「ADB」= 本机 5555 明文。
      var cur = d.chan || 'adb';
      var name = {root: 'Root', shizuku: 'Shizuku', adb: 'ADB', wifi: policyText('无线 ADB','Wireless ADB')};
      var keys = d.multi ? ['adb', 'wifi', 'shizuku', 'root'] : ['adb', 'wifi'];
      keys.forEach(function(k){
        var b = document.createElement('button');
        b.className = 'edit';
        b.textContent = name[k];
        b.style.padding = '0 12px';
        if (k === cur) {
          b.style.background = '#0f6e56';
          b.style.color = '#fff';
          b.style.borderColor = '#0f6e56';
        }
        b.onclick = function(){
          if(pairStarting||bootPoll||chanSwitch||d.transport==='switching'||(wifiConnecting&&k==='wifi'))return;
          if(k===cur && k==='wifi' && d.transport==='wifi'){renderChan();return;}
          if (k === 'wifi' && !d.paired && d.transport!=='wifi') {
            startPairing();
            return;
          }
          switchChan(k);
        };
        box.appendChild(b);
      });
      if(cur==='shizuku')return renderShizuku();
      paintChanRow();
      return d;
    })
    .catch(function(){ return null; });
}

function triggerRecoverAdb(btn){
  if (btn){ btn.disabled = true; btn.textContent = T('bannerRecovering'); }
  toast(T('bannerRecoveringHint'), 4000);
  fetch('/api/recoveradb', {method:'POST'})
    .then(function(r){ return r.json(); })
    .then(function(d){
      if (btn){ btn.disabled = false; btn.textContent = T('bannerRecoverNow'); }
      if (d && d.recovered){
        toast(T('bannerRecoverOk'));
        load(true);
        renderChan();
        return;
      }
      var m = (d && d.msg) ? d.msg : ((d && d.status) ? d.status : '');
      toast(T2('bannerRecoverFail', {m: m || 'unknown'}), 5000);
      load(true);
    })
    .catch(function(){
      if (btn){ btn.disabled = false; btn.textContent = T('bannerRecoverNow'); }
      toast(T2('bannerRecoverFail', {m: 'error'}), 4000);
    });
}

// TLS is ready before the potentially slow package list. Only refresh the channel row.
window.__onTransportReady = function(){
  if(!document.hidden && document.getElementById('settings').classList.contains('show'))renderChan();
};
window.__onAdbRecovered = function(){
  renderChan(); if(tuneData)bootQuery('state');
  if (!adbOk && !bootPoll && !chanSwitch) load(true);
};

/* 切换执行通道并立刻重判连接状态 */
function switchChan(k){
  if(chanSwitch||bootPoll||pairStarting)return;
  chanSwitch=k; ++chanSeq; paintChanRow();
  wifiRetry=k==='wifi' && lastChan && lastChan.chan==='wifi';
  fetch('/api/setchan', {method:'POST', headers:{'Content-Type':'application/json'},
                         body: JSON.stringify({chan: k})})
    .then(function(r){ return r.json(); })
    .then(function(d){
      if(!d||!d.ok)throw Error('channel');
      chanSwitch='';
      wifiConnecting=k==='wifi';
      renderChan();
      readPower();
      // 切完通道主界面的「调试未连接」必须立刻重判 —— 不然要杀进程重启
      // App 才会变成已连接（用户反馈过这个坑）
      invalidatePolicy();load(true,true);
    }).catch(function(){chanSwitch='';renderChan();toast(T('connFail'));});
}

/* Shizuku 状态：仅多通道版显示。服务未运行 / 未授权 / 已授权 三态。
   返回 Promise，授权轮询链靠它判断「是不是已经拿到了」。 */
function renderShizuku(){
  if (!document.getElementById('szState')) return Promise.resolve(null);
  return fetch('/api/shizukustate', {method:'POST'})
    .then(function(r){ return r.json(); })
    .then(function(d){
      // 只有多通道版才有 Shizuku 通道；其余情况当它不存在，交给 paintChanRow 决定显示
      lastSz = (d && d.ok && d.multi !== false) ? d : null;
      paintChanRow();
      return d;
    })
    .catch(function(){ lastSz = null; paintChanRow(); return null; });
}

function askShizuku(){
  fetch('/api/shizukuask', {method:'POST'})
    .then(function(r){ return r.json(); })
    .then(function(d){
      if (!d || !d.ok){
        toast(d && d.msg === 'not-running' ? T('szNotRunning') : T('szAskFail'), 5000);
        return;
      }
      if (d.granted){ toast(T('szGranted')); renderShizuku(); return; }
      toast(T('szWait'), 5000);
      // 授权是在 Shizuku 的 Activity 里完成的，用户点「允许」的时机不定。
      // 2/5/8/11 秒各查一次；任一次查到已授权就终止整条链，后面不再发请求。
      // 稀疏散点而不是密集轮询 —— 最多 4 次请求，且提前成功就提前结束。
      shizukuCheckChain([2000, 5000, 8000, 11000], 0);
    })
    .catch(function(){ toast(T('szAskFail')); });
}

/* 依次在给定的绝对时间点（毫秒）检查授权；查到即停，并顺手刷新主界面撤横幅。 */
function shizukuCheckChain(times, i){
  if (i >= times.length) return;
  var delay = (i === 0) ? times[0] : (times[i] - times[i - 1]);
  setTimeout(function(){
    renderShizuku().then(function(d){
      if (d && d.usable){      // 只认「真能执行」，不看授权登记
        load(true);          // 已授权：撤横幅 + 重拉列表，链条到此结束
        return;
      }
      shizukuCheckChain(times, i + 1);
    });
  }, delay);
}

function renderSettings(){
  var din = document.getElementById('battDesignIn');
  if (din && lastBattery && lastBattery.design_mah > 0){
    // 只有「用户手动设的」才回填到输入框；自动读到/兜底值只做 placeholder，
    // 否则会让人以为自己设过
    var isUser = lastBattery.design_src === 'user';
    din.value = isUser ? String(lastBattery.design_mah) : '';
    din.placeholder = String(lastBattery.design_mah);
  }
  var n = document.querySelectorAll('#nameBar .seg');
  for (var i = 0; i < n.length; i++)
    n[i].classList.toggle('on', n[i].getAttribute('data-name') === appName);
  var t = document.querySelectorAll('#themeBar .seg');
  for (var j = 0; j < t.length; j++)
    t[j].classList.toggle('on', t[j].getAttribute('data-theme') === themeMode);
  var g = document.querySelectorAll('#langBar .seg');
  for (var m = 0; m < g.length; m++)
    g[m].classList.toggle('on', g[m].getAttribute('data-lang') === langMode);
  var tc = document.getElementById('tipChk');
  if (tc) tc.checked = showTip;
  renderIcons();
  renderChan();
  loadSafetyStatus();
}

/* 切换语言后刷新所有动态内容 */
function relang(){
  applyLang();
  render();
  renderSettings();
  if (lastBattery) updateBattery(lastBattery);
  var tb = document.getElementById('tuneBody');
  if (tb && tb.innerHTML) renderTune();
  if (document.getElementById('millet').classList.contains('show')) renderMillet();
  updateStat();
}

function openSettings(){
  updateIdxAt();                // 先用缓存值填上，别等列表刷新
  iconExpanded = false;         // 图标网格每次进来都是收起的
  renderSettings();
  document.getElementById('settings').classList.add('show');
}

/* 关闭时只摘掉 show：位移动画由 CSS transition 负责，左滑退出与点 × 同一条路径 */
function closeSettings(){
  var st = document.getElementById('settings');
  if (document.activeElement && st && st.contains(document.activeElement) && document.activeElement.blur)
    document.activeElement.blur();
  if (st) st.classList.remove('show');
}

/* ---------- 应用安装与授权（本地 APK/.apk.1 ADB 安装 + 第三方 shell 授权） ---------- */

var apkInstallBusy = false;

function formatApkSize(bytes){
  var n = Number(bytes || 0);
  if (!n || n <= 0) return '';
  if (n >= 1048576) return (n / 1048576).toFixed(n >= 10485760 ? 1 : 2) + ' MB';
  if (n >= 1024) return Math.round(n / 1024) + ' KB';
  return n + ' B';
}

function setApkPickState(busy, labelText){
  apkInstallBusy = !!busy;
  var btn = document.getElementById('apkPickBtn');
  var txt = document.getElementById('apkPickTxt');
  if (btn) btn.disabled = apkInstallBusy;
  if (txt) txt.textContent = labelText || T('apkPickBtn');
}

function apkMetaLine(d){
  if (!d) return '';
  var parts = [];
  var title = d.label || d.file || '';
  if (title){
    if (d.ver) parts.push(title + ' v' + d.ver);
    else parts.push(title);
  }
  if (d.pkg && d.pkg !== title) parts.push(d.pkg);
  var sz = formatApkSize(d.bytes);
  if (sz) parts.push(sz);
  return parts.join(' · ');
}

function apkErrText(code){
  var map = {
    offline: 'apkErrOffline',
    unauthorized: 'apkErrUnauth',
    busy: 'apkErrBusy',
    no_picker: 'apkErrPicker',
    no_activity: 'apkErrPicker',
    bad_ext: 'apkErrExt',
    not_apk: 'apkErrNotApk',
    read_fail: 'apkErrRead',
    storage_unavail: 'apkErrStorage',
    stage_fail: 'apkErrStage',
    restricted: 'apkErrRestricted',
    downgrade: 'apkErrDowngrade',
    incompatible: 'apkErrIncompat',
    abi: 'apkErrAbi',
    storage: 'apkErrStorage',
    sdk: 'apkErrSdk',
    test_only: 'apkErrTestOnly',
    invalid_apk: 'apkErrInvalid',
    denied: 'apkErrDenied',
    timeout: 'apkErrTimeout'
  };
  return T(map[code] || 'apkErrGeneric');
}

var apkClearTimer = null;

function stopApkClearTimer(){
  if (apkClearTimer){
    clearInterval(apkClearTimer);
    apkClearTimer = null;
  }
}

function clearApkStat(){
  stopApkClearTimer();
  var box = document.getElementById('apkInstallStat');
  if (!box) return;
  box.style.display = 'none';
  box.innerHTML = '';
}

function renderApkStat(kind, title, meta, detail){
  var box = document.getElementById('apkInstallStat');
  if (!box) return;
  box.className = 'apk-stat' + (kind ? ' ' + kind : '');
  var html = '<div class="apk-stat-t">' + escHtml(title || '') + '</div>';
  if (meta) html += '<div class="apk-stat-m">' + escHtml(meta) + '</div>';
  if (detail) html += '<div class="apk-stat-d">' + escHtml(detail) + '</div>';
  box.innerHTML = html;
  box.style.display = 'block';
}

function pickLocalApk(){
  if (apkInstallBusy) return;
  stopApkClearTimer();
  setApkPickState(true, T('apkPicking'));
  fetch('/api/pickapk', {method:'POST'})
    .then(function(r){ return r.json(); })
    .then(function(d){
      if (!d || !d.ok){
        setApkPickState(false);
        var msg = apkErrText(d && d.err);
        renderApkStat('err', msg, '', (d && d.msg) || '');
        toast(msg);
      }
    })
    .catch(function(){
      setApkPickState(false);
      var msg = T('apkErrPicker');
      renderApkStat('err', msg, '', '');
      toast(msg);
    });
}

window.__onApkInstall = function(d){
  if (!d) return;
  var ph = d.phase || '';
  if (ph === 'cancelled'){
    setApkPickState(false);
    return;
  }
  stopApkClearTimer();
  if (ph === 'reading'){
    setApkPickState(true, T('apkReading'));
    renderApkStat('', T('apkReading'), apkMetaLine(d), '');
    return;
  }
  if (ph === 'installing'){
    setApkPickState(true, T('apkInstalling'));
    renderApkStat('', T('apkInstalling'), apkMetaLine(d), '');
    return;
  }
  if (ph === 'done'){
    setApkPickState(false);
    var meta = apkMetaLine(d);
    if (d.self){
      var selfMsg = T('apkOkSelf');
      renderApkStat('ok', selfMsg, meta, '');
      toast(selfMsg);
      return;
    }
    toast(T('apkOk'));
    if (typeof load === 'function') load(true);
    var left = 5;
    renderApkStat('ok', T2('apkOkCd', {s: left}), meta, '');
    apkClearTimer = setInterval(function(){
      left--;
      if (left <= 0){
        clearApkStat();
      } else {
        renderApkStat('ok', T2('apkOkCd', {s: left}), meta, '');
      }
    }, 1000);
    return;
  }
  if (ph === 'fail'){
    setApkPickState(false);
    var errMsg = apkErrText(d.err);
    renderApkStat('err', errMsg, apkMetaLine(d), d.detail || '');
    toast(errMsg);
  }
};

/* 只渲染「主动申请过」的应用：后端给的就是这份名单，不再拿全量应用表来筛 */
var relayItems = [];

function openRelay(){
  document.getElementById('relay').classList.add('show');
  if (!apkInstallBusy) setApkPickState(false);
  loadRelay();
}

function closeRelay(){
  document.getElementById('relay').classList.remove('show');
}

function loadRelay(){
  fetch('/api/relaylist', {method:'POST'})
    .then(function(r){ return r.json(); })
    .then(function(d){
      relayItems = (d && d.items) || [];
      renderRelay();
    })
    .catch(function(){ relayItems = []; renderRelay(); });
}

function renderRelay(){
  var box = document.getElementById('relayList');
  if (!box) return;
  if (!relayItems.length){
    box.innerHTML = '<p class="his-empty">' + escHtml(T('relayEmpty')) + '</p>';
    return;
  }
  var html = '';
  for (var i = 0; i < relayItems.length; i++){
    var it = relayItems[i] || {};
    var pkg = it.pkg || '';
    var on = !!it.granted;
    var right = '<label class="switch"><input type="checkbox" data-pkg="' + escHtml(pkg) + '"'
      + (on ? ' checked' : '') + '><span class="slider"></span></label>';
    html += '<div class="relay-row">'
          +   '<div class="relay-info">'
          +     '<div class="relay-name">' + escHtml(it.label || pkg) + '</div>'
          +     '<div class="relay-pkg">' + escHtml(pkg) + '</div>'
          +   '</div>'
          +   right
          + '</div>';
  }
  box.innerHTML = html;
  var els = box.querySelectorAll('input[data-pkg]');
  for (var j = 0; j < els.length; j++){
    els[j].onchange = function(){
      var pkg = this.getAttribute('data-pkg');
      var want = this.checked;
      var el = this;
      fetch('/api/relayset', {method:'POST', headers:{'Content-Type':'application/json'},
                              body: JSON.stringify({pkg: pkg, on: want})})
        .then(function(r){ return r.json(); })
        .then(function(d){
          if (!d || !d.ok || (want && !d.granted)){
            el.checked = !want;
            toast(d && d.err === 'nosig' ? T('relayNoSig') : T('relayFail'));
            return;
          }
          toast(want ? T('relayOn') : T('relayOff'));
          if (!want) loadRelay();   // 撤销后该条会从列表里消失，重新拉一次
        })
        .catch(function(){ el.checked = !want; toast(T('relayFail')); });
    };
  }
}

/* ---------- 操作历史 + 归档/限制列表备份与一键恢复 ---------- */

var bkBusy = false;

function setBkBusy(on){
  bkBusy = !!on;
  ['bkSaveBtn', 'bkShareBtn', 'bkImportBtn', 'bkDirBtn', 'bkDirReset'].forEach(function(id){
    var el = document.getElementById(id);
    if (el) el.disabled = bkBusy;
  });
}

function renderBkStat(kind, title, meta){
  var box = document.getElementById('bkStat');
  if (!box) return;
  if (!title){
    box.style.display = 'none';
    box.innerHTML = '';
    return;
  }
  box.className = 'apk-stat' + (kind ? ' ' + kind : '');
  var html = '<div class="apk-stat-t">' + escHtml(title) + '</div>';
  if (meta) html += '<div class="apk-stat-m">' + escHtml(meta) + '</div>';
  box.innerHTML = html;
  box.style.display = 'block';
}

function collectBackupLists(){
  var archived = [], restricted = [], observed = [], labels = Object.create(null);
  var seen=new Set();
  for (var i = 0; i < apps.length; i++){
    var a = apps[i];
    if (!a || !a.pkg || seen.has(a.pkg)) continue;
    if(a.pkg==='com.henry.appmanager'||a.pkg==='com.henry.appmanager.multi'||!/^[A-Za-z0-9._]{2,160}$/.test(a.pkg))continue;
    seen.add(a.pkg);
    if (a.frozen&&!a.disabledOnly){
      archived.push(a.pkg);
      if (a.label) labels[a.pkg] = a.label;
    }
    // Match the Home snapshot. A journal identifies ownership, not current state.
    if (a.restricted){
      restricted.push(a.pkg);
      if(HAS_BRIDGE&&(!a.managed||a.policy!=='limited'))observed.push(a.pkg);
      if (a.label) labels[a.pkg] = a.label;
    }
  }
  return {archived: archived, restricted: restricted, observed_restricted: observed, labels: labels};
}

function updateBkCount(){
  var el = document.getElementById('bkCount');
  if (!el) return;
  var cur = collectBackupLists();
  el.textContent = T2('bkCountFmt', {a: cur.archived.length, r: cur.restricted.length});
}

function applyBkDirState(d){
  if (!d) return;
  var tx = document.getElementById('bkDirText');
  var rst = document.getElementById('bkDirReset');
  if (tx && d.dir) tx.textContent = d.dir;
  if (rst) rst.style.display = d.custom ? '' : 'none';
}

function loadBackupState(){
  updateBkCount();
  if (!HAS_BRIDGE) return;
  fetch('/api/backupstate', {method:'POST'})
    .then(function(r){ return r.json(); })
    .then(function(d){ if (d && d.ok) applyBkDirState(d); })
    .catch(function(){});
}

function doBackupSave(){
  if (bkBusy) return;
  if (!apps.length){ toast(T('bkNeedList')); return; }
  var cur = collectBackupLists();
  if (!cur.archived.length && !cur.restricted.length){
    toast(T('bkEmptyList'));
    return;
  }
  setBkBusy(true);
  renderBkStat('', T('bkSaving'), '');
  fetch('/api/backupsave', {
    method:'POST',
    headers:{'Content-Type':'application/json'},
    body: JSON.stringify(cur)
  }).then(function(r){ return r.json(); })
    .then(function(d){
      setBkBusy(false);
      if (d && d.ok){
        var msg = T2('bkSaveOk', {a: d.archived_count || 0, r: d.restricted_count || 0});
        renderBkStat('ok', msg, d.location || d.file || '');
        toast(msg);
      } else {
        var em = T('bkSaveFail');
        renderBkStat('err', em, (d && d.msg) || '');
        toast(em);
      }
    })
    .catch(function(){
      setBkBusy(false);
      renderBkStat('err', T('bkSaveFail'), '');
      toast(T('bkSaveFail'));
    });
}

function doBackupShare(){
  if (bkBusy) return;
  if (!apps.length){ toast(T('bkNeedList')); return; }
  var cur = collectBackupLists();
  if (!cur.archived.length && !cur.restricted.length){
    toast(T('bkEmptyList'));
    return;
  }
  setBkBusy(true);
  toast(T('bkSharing'), 1500);
  cur.lang = lang() === 'en' ? 'en' : 'zh';
  fetch('/api/backupshare', {
    method:'POST',
    headers:{'Content-Type':'application/json'},
    body: JSON.stringify(cur)
  }).then(function(r){ return r.json(); })
    .then(function(d){
      setBkBusy(false);
      if (d && d.ok){
        toast(T('bkShareOk'));
      } else {
        toast(T('bkShareFail'));
      }
    })
    .catch(function(){
      setBkBusy(false);
      toast(T('bkShareFail'));
    });
}

function doBackupChangeDir(){
  if (bkBusy) return;
  setBkBusy(true);
  fetch('/api/backupdir', {
    method:'POST',
    headers:{'Content-Type':'application/json'},
    body: JSON.stringify({action: ''})
  }).then(function(r){ return r.json(); })
    .then(function(d){
      if (!d || !d.ok){
        setBkBusy(false);
        toast(T('apkErrPicker'));
      }
    })
    .catch(function(){
      setBkBusy(false);
      toast(T('apkErrPicker'));
    });
}

function doBackupResetDir(){
  if (bkBusy) return;
  fetch('/api/backupdir', {
    method:'POST',
    headers:{'Content-Type':'application/json'},
    body: JSON.stringify({action: 'reset'})
  }).then(function(r){ return r.json(); })
    .then(function(d){
      if (d && d.ok){
        applyBkDirState(d);
        toast(T('bkDirResetOk'));
      }
    })
    .catch(function(){});
}

function doBackupPickImport(){
  if (bkBusy) return;
  if (!apps.length){ toast(T('bkNeedList')); return; }
  setBkBusy(true);
  toast(T('bkPicking'), 1500);
  fetch('/api/backuppick', {method:'POST'})
    .then(function(r){ return r.json(); })
    .then(function(d){
      if (!d || !d.ok){
        setBkBusy(false);
        toast(T(d && d.err === 'busy' ? 'apkErrBusy' : 'apkErrPicker'));
      }
    })
    .catch(function(){
      setBkBusy(false);
      toast(T('apkErrPicker'));
    });
}

window.__onBackupDir = function(d){
  setBkBusy(false);
  if (!d || d.cancelled) return;
  if (d.ok){
    applyBkDirState(d);
    toast(T2('bkDirUpdated', {d: d.dir || ''}));
  } else {
    toast(T('bkSaveFail'));
  }
};

window.__onBackupPicked = function(d){
  setBkBusy(false);
  if (!d || d.cancelled) return;
  if (!d.ok){
    var em = d.err === 'too_large' ? T('bkTooLarge') : T('bkBadFile');
    renderBkStat('err', em, d.file || '');
    toast(em);
    return;
  }
  var appByPkg = Object.create(null);
  for (var i = 0; i < apps.length; i++) appByPkg[apps[i].pkg] = apps[i];

  var inA = d.archived || [];
  var inR = d.restricted || [];
  var toFreeze = [], ea = 0, ma = 0, protectedArchive=0;
  for (var j = 0; j < inA.length; j++){
    var p = inA[j];
    var a = appByPkg[p];
    if (!a){ ma++; continue; }
    if (a.frozen){ ea++; continue; }
    if (a.archiveProtected||a.safe==="u"||a.safety==="u"){protectedArchive++;continue;}
    toFreeze.push(p);
  }
  var toRestrict = [], er = 0, mr = 0;
  var observed=new Set(d.observed_restricted||[]), extra=[],protectedCount=protectedArchive;
  for (var k = 0; k < inR.length; k++){
    var p2 = inR[k];
    var a2 = appByPkg[p2];
    if (!a2){ mr++; continue; }
    if (a2.restricted){ er++; continue; }
    if (a2.restrictionGuard||a2.managed||a2.frozen){protectedCount++;continue;}
    if(observed.has(p2)){extra.push(p2);continue;}
    toRestrict.push(p2);
  }

  if (!toFreeze.length && !toRestrict.length && !extra.length){
    var noMsg = protectedCount?policyText('已跳过 '+protectedCount+' 个受保护、已归档或已有记录的应用','Skipped '+protectedCount+' protected, archived or previously managed apps'):T('bkNothingToDo');
    renderBkStat('ok', noMsg, d.file || '');
    toast(noMsg);
    return;
  }

  var metaParts = [];
  if (d.exported_at) metaParts.push(d.exported_at);
  if (d.device) metaParts.push(d.device);
  var metaStr = metaParts.length ? (' (' + metaParts.join(' · ') + ')') : '';
  var warnStr = '';
  var bodyText = T2('bkConfirmBody', {
    f: escHtml(d.file || 'backup.json'),
    meta: escHtml(metaStr),
    ta: inA.length, na: toFreeze.length, ea: ea, ma: ma,
    tr: inR.length, nr: toRestrict.length, er: er, mr: mr,
    warn: escHtml(warnStr)
  });

  if(protectedCount)bodyText+=policyText('\n• 受保护、已归档或已有记录，跳过 '+protectedCount+' 个','\n• Protected, archived or managed, skipped '+protectedCount);
  var actions=[];
  if(extra.length){
    bodyText+=policyText('\n\n另有 '+extra.length+' 个应用原先受限，但没有完整限制记录。对这些应用使用标准限制可能比原来更严格。','\n\nAnother '+extra.length+' apps were restricted without a complete record. Standard limits may be stricter than before.');
    if(toFreeze.length||toRestrict.length)actions.push({label:policyText('恢复并跳过这 '+extra.length+' 个','Restore and skip these '+extra.length),cb:function(){runBackupRestore(toFreeze,toRestrict,d.file||'');}});
    actions.push({label:policyText('一并恢复，对这 '+extra.length+' 个应用执行标准限制','Include these '+extra.length+' apps with standard limits'),cb:function(){runBackupRestore(toFreeze,toRestrict.concat(extra),d.file||'');}});
  }else actions.push({label:T('bkRestoreGo'),cb:function(){runBackupRestore(toFreeze,toRestrict,d.file||'');}});
  actions.push({label:T('cancel'),cb:null});
  showChoice(T('bkConfirmTitle'),bodyText,actions);
};

function runBackupRestore(toFreeze, toRestrict, fileName){
  if (bkBusy) return;
  setBkBusy(true);
  renderBkStat('', T('bkRestoring'), fileName);
  beginPolicy();
  fetch('/api/backuprestore', {
    method:'POST',
    headers:{'Content-Type':'application/json'},
    body: JSON.stringify({archived: toFreeze, restricted: toRestrict})
  }).then(function(r){ return r.json(); })
    .then(function(d){
      endPolicy();
      setBkBusy(false);
      if (!d || !d.ok){
        var em = (d && (d.err === 'offline' || d.err === 'unauthorized'))
            ? T('bkRestoreOffline') : T('bkRestoreFail');
        renderBkStat('err', em, (d && d.msg) || '');
        toast(em);
        return;
      }
      var hasFail = (d.freeze_fail || 0) > 0 || (d.restrict_fail || 0) > 0;
      var msg = hasFail
          ? T2('bkRestoreFailPart', {fa: d.freeze_ok || 0, ff: d.freeze_fail || 0,
                                     ra: d.restrict_ok || 0, rf: d.restrict_fail || 0})
          : T2('bkRestoreDone', {fa: d.freeze_ok || 0, ra: d.restrict_ok || 0});
      renderBkStat(hasFail ? 'err' : 'ok', msg, fileName);
      toast(msg);
      loadHistory();
      load(true,true);
    })
    .catch(function(){
      endPolicy();load(true,true);
      setBkBusy(false);
      renderBkStat('err', T('bkRestoreFail'), '');
      toast(T('bkRestoreFail'));
    });
}

function openHistory(){
  document.getElementById('history').classList.add('show');
  loadBackupState();
  loadHistory();
}

function closeHistory(){
  document.getElementById('history').classList.remove('show');
}

function loadHistory(){
  fetch('/api/history', {method:'POST'})
    .then(function(r){ return r.json(); })
    .then(function(d){
      var inp = document.getElementById('hisLimit');
      if (inp && d && typeof d.limit === 'number') inp.value = d.limit;
      renderHistory((d && d.items) || []);
    })
    .catch(function(){
      renderHistory([]);
    });
}

/* 应用名用本地已经拿到的 apps 补：后端只存包名，逐条查 shell 太慢。
   🔴 字段名是 pkg 不是 package —— 写错过一次，导致历史里全显示包名。 */
function appLabelOf(pkg){
  for (var i = 0; i < apps.length; i++){
    if (apps[i].pkg === pkg) return apps[i].label || pkg;
  }
  return pkg;
}

function fmtHisTime(ms){
  var d = new Date(ms);
  if (isNaN(d.getTime())) return '';
  function p(n){ return n < 10 ? '0' + n : '' + n; }
  return d.getFullYear() + '-' + p(d.getMonth() + 1) + '-' + p(d.getDate())
       + ' ' + p(d.getHours()) + ':' + p(d.getMinutes());
}

/* 最近一次渲染的历史条目：列表后到、面板已开时用它补渲染名字 */
var hisCache = [];

function renderHistory(items){
  hisCache = items || [];
  var box = document.getElementById('hisList');
  if (!box) return;
  if (!items.length){
    box.innerHTML = '<p class="his-empty">' + T('hisEmpty') + '</p>';
    return;
  }
  var html = '';
  for (var i = 0; i < items.length; i++){
    var it = items[i] || {};
    var pkg = it.p || '';
    var act = it.a || '';
    var opKey = 'op_' + act;
    var opName = T(opKey);
    if (opName === opKey) opName = act;          // 没配到翻译就退回原始动作名
    html += '<div class="his-item">'
          +   '<div class="his-l1">'
          +     '<span class="his-name">' + escHtml(appLabelOf(pkg)) + '</span>'
          +     '<span class="his-op op-' + escHtml(act) + '">' + escHtml(opName) + '</span>'
          +   '</div>'
          +   '<div class="his-l2">' + escHtml(pkg) + ' · ' + escHtml(fmtHisTime(it.t)) + '</div>'
          + '</div>';
  }
  box.innerHTML = html;
}

function escHtml(s){
  return String(s == null ? '' : s)
    .replace(/&/g, '&amp;').replace(/</g, '&lt;').replace(/>/g, '&gt;')
    .replace(/"/g, '&quot;');
}

function saveKeep(){ localStorage.setItem('keep', JSON.stringify(Array.from(keep))); }
function toast(msg, ms){
  var t = document.getElementById('toast');
  var len = (msg || '').length;
  t.textContent = msg;
  // 超过 40 字换成更宽的左对齐样式，否则窄框会把长句顶成一条竖长条
  t.classList.toggle('long', len > 40);
  t.classList.add('show');
  clearTimeout(t._h);
  // 停留时间随字数走：20 字以内保持 2.2s，每多 1 字加 80ms，最长 5s
  // （编译失败那种 70+ 字的解释，2.2s 根本读不完）
  var dur = ms || Math.min(5000, 2200 + Math.max(0, len - 20) * 80);
  _toastTaps = 0;   // 新提示重新计数
  t._h = setTimeout(function(){ t.classList.remove('show'); }, dur);
}

/* 提示挡着屏幕时，点两下就关掉（累计两次，单次点击不打断操作） */
var _toastTaps = 0;
document.addEventListener('touchstart', function(){
  var t = document.getElementById('toast');
  if (!t || !t.classList.contains('show')) return;
  if (++_toastTaps >= 2){
    _toastTaps = 0;
    clearTimeout(t._h);
    t.classList.remove('show');
  }
}, {passive:true});

function askConfirm(msg, onOk, opt){
  var m = document.getElementById('modal');
  document.getElementById('modal-msg').textContent = msg;
  var cancel = document.getElementById('modal-cancel');
  var ok = document.getElementById('modal-ok');
  var box = document.getElementById('modal-opt');
  var cb = document.getElementById('modal-opt-cb');
  // askA11yChoice 会把取消键临时改成「经典查找」，这里复位，避免串到别的弹窗
  cancel.textContent = T('cancel');
  // opt = {text, key}：带「下次不再提示」复选框
  if (opt){
    document.getElementById('modal-opt-tx').textContent = opt.text;
    box.style.display = 'flex';
    cb.checked = false;
  } else {
    box.style.display = 'none';
  }
  cancel.style.display = '';
  cancel.style.flex = '';
  ok.style.flex = '';
  ok.disabled = false;
  cancel.disabled = false;
  ok.textContent = T('confirm');
  m.classList.add('show');
  ok.onclick = function(){
    m.classList.remove('show');
    if (opt && cb.checked) localStorage.setItem(opt.key, '1');
    onOk();
  };
  cancel.onclick = function(){
    m.classList.remove('show');
  };
}

/* 只读信息弹窗：内容支持 HTML，只有「知道了」一个按钮 */
function askInfo(html){
  var m = document.getElementById('modal');
  document.getElementById('modal-msg').innerHTML = html;
  var cancel = document.getElementById('modal-cancel');
  cancel.style.display = 'none';
  cancel.style.flex = '';
  cancel.disabled = false;
  cancel.textContent = T('cancel');
  document.getElementById('modal-opt').style.display = 'none';
  var ok = document.getElementById('modal-ok');
  ok.style.flex = '';
  ok.disabled = false;
  ok.textContent = T('ok');
  m.classList.add('show');
  ok.onclick = function(){ m.classList.remove('show'); };
}

/* 首次使用 / 调试未开启时的操作指引 */
function showGuide(){
  askInfo(
    '<div class="info-title">' + T('guideTitle') + '</div>'
    + '<div class="info-step"><b>1</b><span>' + T('guide1') + '</span></div>'
    + '<div class="info-step"><b>2</b><span>' + T('guide2') + '</span></div>'
    + '<div class="info-step"><b>3</b><span>' + T('guide3') + '<br><code>adb tcpip ' + adbPort + '</code></span></div>'
    + '<div class="info-step"><b>4</b><span>' + T('guide4') + ' ↻</span></div>'
    + '<div class="info-step"><b>5</b><span>' + T('guide5') + '</span></div>'
    + '<div class="info-note">' + T('guideNote') + '</div>'
    + '<div class="info-port">'
    +   '<span>' + T('portAsk') + '</span> <a href="#" id="lnkPort">' + T('portSet') + '</a>'
    +   '<div id="portBox" style="display:none">'
    +     '<input id="portIn" type="number" inputmode="numeric" min="1024" max="65535" value="' + adbPort + '">'
    +     '<button id="portSave">' + T('portSave') + '</button>'
    +     '<div class="port-range">' + T('portRange') + '</div>'
    +   '</div>'
    + '</div>'
  );
  var lk = document.getElementById('lnkPort');
  if (lk) lk.onclick = function(e){
    if (e) e.preventDefault();
    var box = document.getElementById('portBox');
    var inp = document.getElementById('portIn');
    if (box) box.style.display = 'flex';
    if (inp) { inp.value = adbPort; inp.focus(); inp.select(); }
    return false;
  };
  var sv = document.getElementById('portSave');
  if (sv) sv.onclick = savePort;
}

/* 保存自定义端口。成功后就地重绘引导弹窗 —— 第 3 步的命令要跟着变，
   用户照着新命令去电脑上执行，两边端口才一致。 */
function savePort(){
  var inp = document.getElementById('portIn');
  var v = parseInt(inp ? inp.value : '', 10);
  if (!(v >= 1024 && v <= 65535)){ toast(T('portBad')); return; }
  fetch('/api/setport', {method:'POST', headers:{'Content-Type':'application/json'},
                         body: JSON.stringify({port: v})})
    .then(function(r){ return r.json(); })
    .then(function(d){
      if (!d || !d.ok){ toast(T('portBad')); return; }
      adbPort = d.port || v;
      toast(T2('portSaved', {p: adbPort}));
      showGuide();
      load(true);
    })
    .catch(function(){ toast(T('portBad')); });
}

/* 排序规则：主列表与白名单列表共用 */
function applySort(arr, mode){
  if (mode === 'mem') {
    arr.sort(function(a, b){ return (b.pss || 0) - (a.pss || 0); });
  } else if (mode === 'idle') {
    // 时间戳越小 = 越久没被前台打开 = 排越前；从未用过（0）排最前
    arr.sort(function(a, b){
      var la = (idleMap && idleMap[a.pkg]) || 0;
      var lb = (idleMap && idleMap[b.pkg]) || 0;
      return la - lb;
    });
  } else if (mode === 'power') {
    // 当前估算功率（W）降序；已归档应用沉底；同功率按累计 CPU 与内存排
    arr.sort(function(a, b){
      var fa = a.frozen ? 1 : 0, fb = b.frozen ? 1 : 0;
      if (fa !== fb) return fa - fb;
      var dp = (b.power_w || 0) - (a.power_w || 0);
      if (Math.abs(dp) > 1e-6) return dp;
      var dc = (b.cpu_ms || 0) - (a.cpu_ms || 0);
      if (dc !== 0) return dc;
      return (b.pss || 0) - (a.pss || 0);
    });
  } else if (mode === 'cpu') {
    // 累计 CPU 时间（毫秒），大的排前面
    arr.sort(function(a, b){ return (b.cpu_ms || 0) - (a.cpu_ms || 0); });
  } else if (mode === 'wake') {
    // alarm 唤醒次数，大的排前面；已归档应用无法再唤醒，统一沉底（避免历史累计或 0 唤醒时排到前排）
    arr.sort(function(a, b){
      var fa = a.frozen ? 1 : 0, fb = b.frozen ? 1 : 0;
      if (fa !== fb) return fa - fb;
      return (b.wakeups || 0) - (a.wakeups || 0);
    });
  }
}

/* 白名单置顶：只在 Millet 白名单页用，主界面不参与
   （sort 稳定，非白名单之间保持原顺序） */
function whiteFirst(arr){
  arr.sort(function(a, b){ return (b.white ? 1 : 0) - (a.white ? 1 : 0); });
}

/* 距上次前台打开的时长：15 s / 5 m / 3 h / 1 d */
function fmtAgo(ts){
  if (!ts) return '';
  var s = Math.round((Date.now() - ts) / 1000);
  if (s < 0) s = 0;
  if (s < 60) return s + 's';
  var m = Math.floor(s / 60);
  if (m < 60) return m + 'm';
  var h = Math.floor(m / 60);
  if (h < 24) return h + 'h';
  return '>24h';
}

/* 副行：运存占用 + 上次打开时间 + 当前估算功率（非唤醒排序）或唤醒次数（仅唤醒排序）+ 进程数 */
function subline(a, mode){
  var m = mode || sortMode;
  var mb = Math.round((a.pss || 0) / 1024);
  var items = [];
  if (mb > 0){
    items.push('<span class="mem-i">' + mb + 'M</span>');
    var pct = memTotal ? (a.pss * 100.0 / memTotal) : 0;
    if (pct >= 0.1) items.push('<span class="mem-i">' + pct.toFixed(1) + '%</span>');
  }
  if (idleMap){
    var ago = fmtAgo(idleMap[a.pkg]) || T('agoNever');
    items.push('<span class="mem-i ago">' + ago + '</span>');
  }
  if (m === 'wake'){
    if (a.wakeups > 0){
      items.push('<span class="mem-i ago">' + a.wakeups + '/w</span>');
    }
  } else if (!a.frozen && (a.procs > 0 || a.pss > 0 || (a.power_w && a.power_w > 0))){
    var pw = Number(a.power_w || 0);
    var pwrTxt = pw < 0.01 ? '&lt;0.01W' : pw.toFixed(2) + 'W';
    items.push('<span class="mem-i pwr' + (pw >= 0.5 ? ' hi' : '') + '">' + pwrTxt + '</span>');
  }
  // 非归档应用附带按需「权限」二字入口（无箭头，排在「N进程 ›」左边，0 后台监听）
  if (!a.frozen){
    items.push('<span class="mem-i"><span class="proc-btn ops-btn" data-opsbtn="' + escHtml(a.pkg) + '">'
        + T('opsBtn') + '</span></span>');
  }
  // 有几条进程就标几条（1 条也标），点开能看是哪条、占多少内存
  if (a.procs > 0){
    items.push('<span class="mem-i"><span class="proc-btn" data-procbtn="' + a.pkg + '">'
        + a.procs + T('procs')
        + '<svg class="chev" viewBox="0 0 24 24" fill="none" stroke="currentColor"'
        +   ' stroke-width="2.6" stroke-linecap="round" stroke-linejoin="round" aria-hidden="true">'
        +   '<path d="M9 5l7 7-7 7"/></svg></span></span>');
  }
  if (!items.length) return '';
  // 绿点 = 真正还在活动：有内存占用、未被归档，且系统里还有 cached/empty
  // 之外的进程（只被缓存着的应用不点绿点，避免满屏都是点）。
  // 🔴 不再排除「已限制」的应用：限制只是压后台，它现在有进程在跑就是活动，
  //    不亮会出现「进程有绿点、包名没绿点」的矛盾。
  var live = mb > 0 && a.active && !a.frozen;
  return '<div class="mem">' + (live ? '<i class="dot-live"></i>' : '')
       + '<div class="mem-w"><div class="mem-t">' + items.join('') + '</div></div></div>';
}

/* ---- 进程明细：点「N 进程 ›」才查，后台不主动刷 ---- */
function fmtProcMem(b){
  if (!b) return '—';
  var mb = b / 1048576;
  return (mb >= 100 ? Math.round(mb) : mb.toFixed(1)) + 'M';
}

/* CPU 累计时间：按分钟展示。< 1m / 46m / 1h2m / >24h */
function fmtCpu(s){
  if (!s) return '—';
  var p = String(s).split(':');
  var sec = -1;
  if (p.length === 3) sec = (+p[0]) * 3600 + (+p[1]) * 60 + (+p[2]);
  else if (p.length === 2) sec = (+p[0]) * 60 + (+p[1]);
  if (sec < 0 || isNaN(sec)) return s;
  if (sec >= 86400) return '>24h';
  if (sec < 60) return '<1m';
  var h = Math.floor(sec / 3600), m = Math.floor((sec % 3600) / 60);
  if (h > 0) return h + 'h' + m + 'm';
  return m + 'm';
}

function procsHtml(list){
  var h = '';
  for (var i = 0; i < list.length; i++){
    var p = list[i];
    // 双开 / 手机分身的进程同名，标一个「·多开」才分得清
    var nm = (p.name || T('procMain')) + (p.multi ? '·' + T('procMulti') : '');
    h += '<div class="proc-row">'
       + '<i class="proc-dot' + (p.active ? ' live' : '') + '"></i>'
       + '<span class="proc-nm">' + nm + '</span>'
       + '<span class="proc-cpu">' + fmtCpu(p.cpu) + '</span>'
       + '<span class="proc-mem">' + fmtProcMem(p.mem) + '</span>'
       + '<span class="proc-oom">oom' + (p.oom == null ? '—' : p.oom) + '</span>'
       + '</div>';
  }
  return h;
}

function toggleProcs(pkg, btn){
  var li = btn.closest('li');
  if (!li) return;
  var nxt = li.nextElementSibling;
  if (nxt && nxt.classList.contains('proc-wrap')){   // 已展开 → 收起
    nxt.parentNode.removeChild(nxt);
    btn.classList.remove('open');
    return;
  }
  if (!adbOk){ toast(T('tAdbOff')); return; }
  btn.classList.add('open');
  var wrap = document.createElement('li');
  wrap.className = 'proc-wrap';
  wrap.innerHTML = '<div class="proc-row"><span class="proc-nm">' + T('procLoading') + '</span></div>';
  li.parentNode.insertBefore(wrap, li.nextSibling);
  fetch('/api/procs', {method:'POST', headers:{'Content-Type':'application/json'},
        body: JSON.stringify({pkg: pkg})})
    .then(function(r){ return r.json(); })
    .then(function(d){
      if (!d || !d.ok || !d.procs || !d.procs.length){
        wrap.innerHTML = '<div class="proc-empty">' + T('procNone') + '</div>';
        return;
      }
      wrap.innerHTML = procsHtml(d.procs);
    })
    .catch(function(){
      wrap.innerHTML = '<div class="proc-row"><span class="proc-nm">' + T('tUnknown') + '</span></div>';
    });
}

/* 系统标记：小号，紧跟应用名，不占右下角 */
function sysTag(a){
  return a.system ? '<span class="tag sys">' + T('tagSystem') + '</span>' : '';
}

/* 安全分级徽标：已收录按分级显示；未收录系统应用谨慎，未收录普通应用进阶兜底；用户关闭「展示标签」时主界面隐藏 */
var SF_KEY = {u: 'sfU', e: 'sfE', a: 'sfA', r: 'sfR'};
var SAFE_TAGS = 'safeShowTags';
function isSafeTagsOn(){ return localStorage.getItem(SAFE_TAGS) !== '0'; }
function safeTag(a){
  if (!a || !a.pkg || !isSafeTagsOn()) return '';
  var lv = (a.safe && SF_KEY[a.safe]) ? a.safe : (a.system ? 'e' : 'a');
  return '<span class="tag sf sf-' + lv + '" data-safe="' + escHtml(a.pkg) + '" role="button">'
       + T(SF_KEY[lv]) + '</span>';
}

/* 安全识别库状态 + 规则浏览页 + 每周自动静默检查更新 */
var safeBusy = false;
var safeDictKnown = false, safeDictDownloaded = false;
var safeExCount = -1;
var SAFE_AUTO = 'safeAuto', SAFE_LAST = 'safeLast';
var rulesLevel = '', rulesOffset = 0, rulesHasMore = false, rulesLoading = false, rulesQTimer = null;

function isSafeAutoOn(){ return localStorage.getItem(SAFE_AUTO) !== '0'; }

function renderSafetyState(d){
  var st = document.getElementById('safeState');
  var btn = document.getElementById('safeSyncBtn');
  var clr = document.getElementById('safeClrBtn');
  if (d && d.ok){
    safeDictKnown = true;
    safeDictDownloaded = !!d.downloaded;
    if (typeof updateIdxHint === 'function') updateIdxHint();
  }
  if (!st || !btn) return;
  if (!d || !d.ok){
    st.textContent = '—';
    return;
  }
  if (d.downloaded){
    var exN = safeExCount;
    var exTxt = exN >= 0 ? T2('safeStateEx', {ex: exN}) : T('safeExOffline');
    var exCls = exN > 0 ? 'safe-ex-hi' : '';
    st.innerHTML = '<div class="safe-stat-main">' + escHtml(T2('safeStatePub', {n: d.count || 0})) + '</div>'
      + '<div class="safe-stat-sub"><span class="' + exCls + '">'
      + escHtml(exTxt) + '</span> · ' + (d.size_kb || 0) + ' KB</div>';
    btn.textContent = safeBusy ? T('safeSyncing') : T('safeUpdate');
    if (clr) clr.style.display = '';
  } else {
    st.innerHTML = '<div class="safe-stat-main">' + escHtml(T2('safeStateBuiltin', {n: d.builtin_count || 0})) + '</div>';
    btn.textContent = safeBusy ? T('safeSyncing') : T('safeDownload');
    if (clr) clr.style.display = 'none';
  }
  btn.disabled = safeBusy;
  if (clr) clr.disabled = safeBusy;
}
var safeLastStatus = null;
function loadSafetyStatus(cb){
  fetch('/api/safetystatus', {method:'POST'})
    .then(function(r){ return r.json(); })
    .then(function(d){
      safeLastStatus = d;
      renderSafetyState(d);
      if (cb) cb(d);
    })
    .catch(function(){});
  if(document.getElementById('rulesCard').style.display==='none' || rulesTab==='opt')return;
  fetch('/api/exstatus', {method:'POST'})
    .then(function(r){ return r.json(); })
    .then(function(d){
      safeExCount = (d && d.ok && typeof d.count === 'number') ? d.count : -1;
      if (safeLastStatus) renderSafetyState(safeLastStatus);
    })
    .catch(function(){
      safeExCount = -1;
      if (safeLastStatus) renderSafetyState(safeLastStatus);
    });
}
function ruleSrcText(src){
  if (src === 'runtime_home') return T('rulesSrcHome');
  if (src === 'runtime_ime') return T('rulesSrcIme');
  if (src === 'builtin') return T('rulesSrcBuiltin');
  if (src === 'web_daily') return T('rulesSrcWebDaily');
  if (src === 'uad') return T('rulesSrcUad');
  if (src === 'telemetry') return T('rulesSrcTelemetry');
  if (src === 'unicanta') return T('rulesSrcUnicanta');
  if (src === 'curated') return T('rulesSrcCurated');
  return T('rulesSrcDict');
}
function renderRuleBarCounts(c){
  var bar = document.getElementById('rulesBar');
  if (bar){
    var btns = bar.querySelectorAll('[data-rlv]');
    for (var i = 0; i < btns.length; i++){
      btns[i].classList.toggle('on', (btns[i].getAttribute('data-rlv') || '') === rulesLevel);
    }
  }
  var sum = document.getElementById('rulesSum');
  if (sum && c){
    sum.textContent = T('rulesAll') + ' ' + (c.all || 0)
      + ' · ' + T('sfU') + ' ' + (c.u || 0)
      + ' · ' + T('sfE') + ' ' + (c.e || 0)
      + ' · ' + T('sfA') + ' ' + (c.a || 0)
      + ' · ' + T('sfR') + ' ' + (c.r || 0);
  }
}
function ruleRowHtml(it){
  var lv = it.level || 'r';
  var tag = SF_KEY[lv] ? '<span class="tag sf sf-' + lv + '">' + T(SF_KEY[lv]) + '</span>' : '';
  return '<div class="rule-row" data-rpkg="' + escHtml(it.pkg) + '">'
       +   '<div class="rule-hd">'
       +     '<span class="rule-pkg">' + escHtml(it.pkg) + '</span>'
       +     '<span class="rule-src">' + escHtml(ruleSrcText(it.source)) + '</span>'
       +     tag
       +   '</div>'
       +   '<div class="rule-desc">' + escHtml(it.desc || T('sfEmpty')) + '</div>'
       + '</div>';
}
function loadRules(reset){
  if (rulesLoading) return;
  var box = document.getElementById('rulesList');
  if (!box) return;
  if (reset){
    rulesOffset = 0;
    rulesHasMore = false;
    box.innerHTML = '<div class="panel-loading">' + T('loading') + '</div>';
  }
  rulesLoading = true;
  var qEl = document.getElementById('rulesQ');
  var q = qEl ? qEl.value.trim() : '';
  var reqOff = rulesOffset;
  fetch('/api/safetybrowse', {method:'POST', headers:{'Content-Type':'application/json'},
        body: JSON.stringify({lang: lang() === 'en' ? 'en' : 'zh', level: rulesLevel, offset: reqOff, limit: 60, q: q})})
    .then(function(r){ return r.json(); })
    .then(function(d){
      rulesLoading = false;
      if (!d || !d.ok){
        if (reset) box.innerHTML = '<div class="his-empty">' + T('tUnknown') + '</div>';
        return;
      }
      renderRuleBarCounts(d.counts);
      var items = d.items || [];
      rulesHasMore = !!d.has_more;
      rulesOffset = reqOff + items.length;
      var oldMore = box.querySelector('.rule-more');
      if (oldMore) oldMore.parentNode.removeChild(oldMore);
      if (reset){
        if (!items.length){
          box.innerHTML = '<div class="his-empty">' + T('rulesEmpty') + '</div>';
          return;
        }
        box.innerHTML = '';
        box.scrollTop = 0;
      }
      var html = '';
      for (var i = 0; i < items.length; i++) html += ruleRowHtml(items[i]);
      if (rulesHasMore) html += '<div class="rule-more">' + T('rulesMore') + '</div>';
      box.insertAdjacentHTML('beforeend', html);
    })
    .catch(function(){
      rulesLoading = false;
      if (reset) box.innerHTML = '<div class="his-empty">' + T('tUnknown') + '</div>';
    });
}
/* Offline device check. No provider URLs, package uploads or online rule lookups. */
var optState=null,optSeen=null,optPicked=new Set(),optBusy='',optTimer=0,optEpoch=0,optDirty=false;
function ot(zh,en){return lang()==='en'?en:zh;}
function optWord(key){
  var labels={
    promo:['预装推广','Preloaded promotion'],optional:['可选系统组件','Optional system feature'],
    ads:['系统广告','System advertising'],stats:['使用统计','Usage analytics'],
    collection:['运营商采集相关','Carrier data collection'],content:['内容推荐','Content suggestions'],
    carrier:['入网注册或设备配置','Network registration or provisioning'],core:['系统基础服务','Core system service'],
    diagnostic:['系统诊断','System diagnostics'],protected:['系统依赖或共享身份，保留','Protected dependency or identity'],
    qcc:['高通云连接组件','Qualcomm Cloud Connect'],misight:['小米质量诊断','Xiaomi quality diagnostics'],
    chip:['芯片平台诊断与配置','Chipset diagnostics and provisioning'],platform:['系统广告接口或隐私服务','Platform ad APIs or privacy services'],
    telephony:['SIM、通话或运营商配置','SIM, calling or carrier configuration'],mixed:['统计或诊断兼有其他用途','Mixed-use metrics or diagnostics'],
    qccPersistent:['系统常驻，解限后重启可能仍受限，保留','Persistent, limits may return after restart. Keep.'],suspended:['已暂停，后台进程仍可能运行','Suspended, process may still run'],
    unsupported:['系统不支持单项后台限制','Background control unavailable'],setup:['首次设置尚未完成，保留','Setup incomplete, preserved'],
    reporter:['系统界面报告组件','System UI reporting'],feedback:['用户反馈与日志','Feedback and logs'],
    systemUid:['使用系统 UID，保留','System UID, preserved'],phoneUid:['使用电话服务 UID，保留','Phone service UID, preserved'],
    sharedUid:['共享应用身份，保留','Shared identity, preserved'],systemScope:['系统或其他用户身份，保留','System or other profile, preserved'],
    persistent:['系统标记为常驻，保留','Persistent system process, preserved'],observe:['仅识别，不自动处理','Informational only'],
    ordinary:['非系统预装，保留','User app, preserved'],common:['常用、活跃或有桌面入口','In use or has a launcher'],
    white:['电池豁免，保留','Exempt from battery limits'],risk:['安全规则保护','Protected by a safety rule'],
    unrated:['档位未确认或受保护，已跳过','Unrated or protected, skipped'],
    unknown:['状态不完整，已跳过','Skipped, incomplete status'],offline:['本机通道未就绪','Local channel unavailable'],
    ignored:['已排除','Excluded'],changed:['安装状态已变，已跳过','Installation changed, skipped'],
    existing:['已有管理策略','Existing policy'],archived:['已归档','Already archived'],
    partial:['已限制','Restricted'],failed:['未能确认生效','Could not verify'],
    cancelled:['已停止','Stopped'],busy:['体检正在进行','Check in progress'],
    profile:['请在主用户空间运行','Use the primary Android profile'],invalid:['建议已变化，请重新体检','Run a new check'],
    stale:['报告已过期，请重新体检','Report expired. Run a new check.'],
    schedule:['系统未能安排每周任务','Android could not schedule this job'],
    archive:['归档','Archive'],restrict:['限制','Restrict']
  };
  return labels[key]?labels[key][lang()==='en'?1:0]:ot('操作未完成','Action unavailable');
}
function optTime(ms){return new Date(ms).toLocaleString(lang()==='en'?'en-US':'zh-CN',{hour12:false});}
function optReason(row){
  if(row.grade==='e'||row.grade==='u')return ot('高风险档位，仅建议手动限制后台，不归档。','Higher risk. Only a manual background limit is suggested.');
  if(row.group==='collection')return ot('可能兼有运营商配置功能，限制后可能影响相关服务。','Restrictions may affect carrier services.');
  var why={
    promo:ot('预装推广入口，停用可减少推荐','Preload offers. Disabling can reduce recommendations.'),
    optional:ot('可选预装组件，停用后对应功能不可用','Optional preload. Its feature will be unavailable.'),
    ads:ot('系统广告服务，停用可减少广告请求','System advertising. Disabling may reduce ad requests.'),
    stats:row.action==='archive'?ot('统计或体验调查，建议归档','Analytics or surveys. Consider archiving.'):ot('统计与采样，限制后台以保留组件','Analytics. Limit background activity without disabling.'),
    mixed:ot('统计或日志组件，限制后台可能影响诊断记录。','Restricting this component may affect logging or diagnostics.'),
    collection:ot('运营商采集相关。保留入网注册能力，仅建议限制后台。','Carrier collection. Limit background use only.'),
    content:ot('后台推荐内容，限制后可能延迟刷新','Background suggestions. Updates may be delayed.')
  };
  return why[row.group]||optWord(row.group);
}
function optCall(body){
  return fetch('/api/optimize',{method:'POST',headers:{'Content-Type':'application/json'},body:JSON.stringify(body)})
    .then(function(r){return r.json();}).then(function(d){if(!d||d.ok!==true)throw Error(d&&d.error||'failed');return d;});
}
var weeklyHint=null;
function optHintState(d){
  optSeen=d.seen;
  var a=Number(d.pendingArchive)||0,r=Number(d.pendingRestrict)||0;
  weeklyHint=d.enabled&&d.lastAuto&&a+r>0?{at:d.lastAuto,a:a,r:r}:null;
  updateIdxHint();
}
function optSummary(){
  if(!HAS_BRIDGE)return;
  var seq=optEpoch;
  optCall({op:'summary'}).then(function(d){
    if(seq!==optEpoch)return;
    optHintState(d);
  }).catch(function(){});
}
function optEligible(row){
  var allowed=row.action==='archive'?(row.grade==='r'||row.grade==='a'):
    row.action==='restrict'&&['r','a','e','u'].includes(row.grade);
  return row.state==='ready' && allowed && (optState.ignored||[]).indexOf(row.pkg)<0;
}
function optActions(){
  var box=document.getElementById('optFoot'),report=optState&&optState.report;
  var ready=report?report.rows.filter(optEligible):[];
  if(!ready.length){box.style.display='none';return;}
  var num=ready.filter(function(x){return optPicked.has(x.pkg);}).length;
  box.style.display='flex';
  var all=document.getElementById('optAll'),some=document.getElementById('optChosen');
  all.textContent=ot('全部优化','Apply all')+' ('+ready.length+')';
  some.textContent=ot('优化所选','Selected')+' ('+num+')';
  all.disabled=!!optBusy||!!optState.busy;some.disabled=all.disabled||!num;
}
function renderOpt(){
  var d=optState||{},rep=d.report,body=document.getElementById('optRows');
  var scan=document.getElementById('optScan'),toggle=document.getElementById('optWeekly');
  scan.disabled=!!optBusy||!optState||!!d.busy;
  scan.textContent=optBusy==='apply'?ot('正在优化…','Applying…'):optBusy==='scan'||d.busy?ot('体检中…','Checking…'):rep?ot('重新体检','Check again'):ot('一键体检','Run check');
  toggle.checked=!!d.enabled;toggle.disabled=!!optBusy||!optState;
  document.getElementById('optAutoLabel').textContent=ot('每周体检提醒','Weekly check reminders');
  document.getElementById('optOffline').textContent=ot('仅用本机已保存的规则离线执行，0 上传、0 下载。','Uses only saved local rules. No uploads or downloads.');
  document.getElementById('optWeeklyNote').textContent=ot('每周自动体检。有待优化项时在首页提醒，确认后才会归档或限制。','Check weekly and show suggestions on the home screen. Changes require your confirmation.');
  document.getElementById('optLast').textContent=d.lastAuto?ot('上次自动体检 ','Last weekly check ')+optTime(d.lastAuto):'';
  if(!rep){
    body.innerHTML='<div class="opt-empty">'+(optBusy?ot('正在检查本机应用…','Checking installed apps…'):ot('查找可归档的推广和统计组件，检查可限制的后台服务。体检本身不会更改应用。','Find promotion and analytics components and background services. A check alone changes nothing.'))+'</div>';
    optActions();return;
  }
  var groups={archive:[],restrict:[],offline:[],other:[]},done=0;
  rep.rows.forEach(function(x){
    var pending=x.state==='offline'&&(d.ignored||[]).indexOf(x.pkg)<0;
    groups[optEligible(x)?x.action:pending?'offline':'other'].push(x);
    if(x.state==='done')done++;
  });
  var a=groups.archive.length,r=groups.restrict.length;
  var h='<div class="opt-report"><b>'+ot('体检报告','Report')+'</b><span>'+ot(rep.auto?'每周自动':'手动',rep.auto?'Weekly':'Manual')+'　'+optTime(rep.at)+'</span></div>'
   +'<div class="opt-stats">'+[[rep.matchedOnly?ot('命中规则','Matched'):ot('扫描','Checked'),rep.matchedOnly?rep.matched:rep.total],[ot('建议归档','Archive'),a],[ot('建议限制','Restrict'),r],[ot('已完成','Applied'),done]].map(function(v){return '<div><strong>'+Number(v[1])+'</strong><small>'+v[0]+'</small></div>';}).join('')+'</div>';
  if(rep.offline){
    var issue=rep.issue==='auth'?ot('本机 ADB 尚未授权。仅确认自己发起的系统提示。','Local ADB needs approval. Only approve your own request.'):
      rep.issue==='target'?ot('通道连接的系统与当前容器不符，已停止。','Wrong system connected. Check stopped.'):
      rep.issue==='timeout'?ot('本机通道响应超时，请稍后重新体检。','Local channel timed out. Try the check again.'):
      rep.issue==='port'&&rep.andvm?ot('容器内的 ADB 端口未连接。请先建立指向该容器的本机转发，再重新体检。','Connect a local bridge to this guest before checking again.'):
      rep.issue==='port'?ot('本机 ADB 端口未连接，请先检查调试连接。','Check the local ADB port and reconnect.'):
      ot('本机管理通道未能读取状态，相关条目已跳过。','Local status unavailable. Affected items were skipped.');
    h+='<p class="opt-note">'+issue+'</p>';
    if(rep.issue==='auth')h+='<button type="button" class="opt-link" id="optApprove">'+ot('请求 ADB 授权','Request ADB approval')+'</button>';
  }
  if(!a&&!r&&!rep.offline&&!rep.limited)h+='<p class="opt-note">'+ot('当前没有可执行的建议。','No actionable items right now.')+'</p>';
  h+='<p class="opt-note">'+ot('归档方式与应用列表一致。可在应用列表还原或解限。','Archiving works as in the app list. Restore apps or lift limits there.')+'</p>';
  function section(key,label){
    var rows=groups[key];if(!rows.length)return;
    var other=key==='other'||key==='offline';
    if(key==='other')h+='<details id="optOthers"><summary>'+label+' ('+rows.length+')</summary>';
    else h+='<h3>'+label+' ('+rows.length+')</h3>';
    rows.forEach(function(x){
      var ignored=(d.ignored||[]).indexOf(x.pkg)>=0;
      var p=escHtml(x.pkg),name=escHtml(x.name||x.pkg);
      var note=other?optWord(x.group):optReason(x);
      if(!other&&x.grade)note=T('sf'+x.grade.toUpperCase())+' · '+note;
      if(other&&x.group==='qcc'&&x.qdma)note=ot('高通设备管理与分析（QDMA）','Qualcomm Device Management and Analytics (QDMA)');
      if(other)note+=' · '+(x.state==='done'?ot('已','')+optWord(x.action)+ot('',' applied'):optWord(ignored?'ignored':x.state));
      if(x.state==='done'&&x.tier){
        var tierLabels={disable:ot('L1 已停用','L1 Disabled'),uninstall:ot('L2 已移除用户实例','L2 Removed for user'),binder:ot('L3 已移除用户实例','L3 Removed for user'),suspend:ot('L4 已暂停，进程仍可能运行','L4 Suspended, process may still run')};
        if(tierLabels[x.tier])note=optWord(x.group)+' · '+tierLabels[x.tier];
      }
      h+='<div class="opt-row"><label>'+(!other?'<input type="checkbox" data-opt-pick="'+p+'"'+(optPicked.has(x.pkg)?' checked':'')+(optBusy?' disabled':'')+'>':'')
       +'<span><b>'+name+'</b>'+(name===p?'':'<small>'+p+'</small>')+'<span class="opt-why">'+note+'</span></span></label>';
      if(!other||ignored||x.state==='done')h+='<button class="opt-link" data-opt-skip="'+p+'"'+(optBusy?' disabled':'')+'>'+ (ignored?ot('取消排除','Include'):ot('排除','Exclude'))+'</button>';
      h+='</div>';
    });
    if(key==='other')h+='</details>';
  }
  section('archive',ot('建议归档','Archive'));section('restrict',ot('建议限制后台','Limit background activity'));
  section('offline',ot('暂未判断','Not assessed'));
  section('other',ot('已处理和已保护','Processed and protected'));
  if(rep.noList){
    h+='<p class="opt-note">'+ot('无法读取应用列表。请在应用信息中检查权限，然后重新体检。','Cannot read the app list. Check permissions in App info and try again.')+'</p>';
    h+='<button type="button" class="opt-link" id="optAppInfo">'+ot('应用信息','App info')+'</button>';
  }else if(rep.unresolved>0){
    h+='<p class="opt-note">'+ot('有 '+Number(rep.unresolved)+' 项无法核实，已跳过。',Number(rep.unresolved)+' checks could not be verified and were skipped.')+'</p>';
  }
  body.innerHTML=h;optActions();
}
function optRequest(data){
  if(!HAS_BRIDGE||optBusy)return;
  var id=++optEpoch,op=data.op;optBusy=op;
  var anchor=document.getElementById('optScroll'),pos=anchor.scrollTop,fold=document.getElementById('optOthers'),expanded=fold&&fold.open;
  renderOpt();
  optCall(data).then(function(d){
    if(id!==optEpoch)return;
    optState=d;optBusy='';optHintState(d);
    if(op!=='ignore'&&op!=='weekly')optPicked.clear();
    if(op==='state'&&!d.busy&&d.report&&d.report.auto&&d.report.reviewOnly&&weeklyHint&&
       (Date.now()-d.report.at>=86400000||Date.now()<d.report.at)){
      optRequest({op:'scan'});return;
    }
    renderOpt();
    anchor.scrollTop=op==='scan'||op==='apply'?0:pos;
    if(expanded&&op==='ignore'&&document.getElementById('optOthers'))document.getElementById('optOthers').open=true;
    if(op==='apply'){
      optDirty=true;invalidatePolicy();
      if(!document.getElementById('rules').classList.contains('show')){optDirty=false;load(true,true);}
      toast(ot('已完成 ','Applied ')+d.report.done+' / '+d.report.processed);
    }
    if(op==='ignore')toast(data.value?ot('已排除，手动和自动均跳过','Excluded from all actions'):ot('已取消排除，可重新体检','Included. Run a new check.'));
    if(d.busy&&rulesTab==='opt'){clearTimeout(optTimer);optTimer=setTimeout(function(){optRequest({op:'state'});},1600);}
  }).catch(function(e){
    if(id!==optEpoch)return;
    optBusy='';renderOpt();toast(optWord(e.message));
  });
}
function optApply(all){
  if(optBusy||!optState||!optState.report)return;
  var rep=optState.report,rows=rep.rows.filter(function(x){return optEligible(x)&&(all||optPicked.has(x.pkg));});
  if(!rows.length)return;
  var a=rows.filter(function(x){return x.action==='archive';}).length;
  var msg=ot('归档 '+a+' 个，限制 '+(rows.length-a)+' 个。归档会停用应用，限制可能影响通知。继续吗？',
    'Archive '+a+' and restrict '+(rows.length-a)+'? Apps may be disabled and notifications delayed.');
  if(a)msg+=ot(' 若停用失败，将对符合条件的预装应用尝试移除当前用户实例并请求保留数据，最后尝试强停和暂停。还原后部分设置或权限可能改变。',' If disabling fails, eligible preloads may be removed for this user with data retention requested, then stopped and suspended if necessary. Restoring may not recover all permissions or settings.');
  askConfirm(msg,function(){optRequest({op:'apply',token:rep.token,archiveConsent:a>0,pkgs:rows.map(function(x){return x.pkg;})});});
}
function optOpen(){
  if(!HAS_BRIDGE)return;
  document.getElementById('rules').classList.add('show');
  setRulesTab('opt');
}
function bindOpt(){
  if(!HAS_BRIDGE){document.getElementById('optTab').style.display='none';return;}
  document.getElementById('optScan').onclick=function(){optRequest({op:'scan'});};
  document.getElementById('optAll').onclick=function(){optApply(true);};
  document.getElementById('optChosen').onclick=function(){optApply(false);};
  document.getElementById('optWeekly').onchange=function(){
    var value=this.checked;this.checked=!value;
    optRequest({op:'weekly',enabled:value});
  };
  document.getElementById('optRows').onchange=function(e){
    var p=e.target.getAttribute('data-opt-pick');if(!p)return;
    if(e.target.checked)optPicked.add(p);else optPicked.delete(p);optActions();
  };
  document.getElementById('optRows').onclick=function(e){
    if(e.target.id==='optAppInfo'){
      if(e.isTrusted&&!document.hidden&&!optBusy)fetch('/api/appinfo',{method:'POST'}).catch(function(){toast(T('connFail'));});
      return;
    }
    if(e.target.id==='optApprove'){
      if(!e.isTrusted||document.hidden||optBusy||e.target.disabled)return;
      var button=e.target;button.disabled=true;
      fetch('/api/requestapproval',{method:'POST'}).then(function(r){return r.json();}).then(function(r){
        button.disabled=false;
        if(r&&r.state==='ok'){if(rulesTab==='opt')optRequest({op:'scan'});return;}
        toast(ot('授权后可重新体检。','Run the check again after approval.'));
      }).catch(function(){button.disabled=false;toast(T('connFail'));});
      return;
    }
    var p=e.target.getAttribute('data-opt-skip');if(!p)return;
    optPicked.delete(p);optRequest({op:'ignore',pkg:p,value:(optState.ignored||[]).indexOf(p)<0});
  };
  window.__weeklyReport=optSummary;
  document.addEventListener('visibilitychange',function(){if(!document.hidden)optSummary();});
  optSummary();
}


var rulesTab = 'rules', permsData = null, permsBusy = false, permsCat = '';

function showRulesCard(show){
  var button=document.getElementById('rulesInfo');
  document.getElementById('rulesCard').style.display=show?'':'none';
  button.setAttribute('aria-expanded',String(show));
  button.setAttribute('aria-label',policyText('规则更新','Rule updates'));
}
function rulesCardDefault(){
  try{return localStorage.getItem('rulesCardCollapsed')!=='1';}catch(e){return true;}
}
function setRulesTab(tab,focusDownload){
  rulesTab = tab==='opt' && HAS_BRIDGE ? 'opt' : (tab === 'perms') ? 'perms' : 'rules';
  var optimizing=rulesTab==='opt';
  document.getElementById('optPane').style.display=optimizing?'':'none';
  document.getElementById('rulesInfo').hidden=optimizing;
  showRulesCard(!optimizing&&(focusDownload===true||rulesCardDefault()));
  if(optimizing){
    optRequest({op:'state'});
  }else clearTimeout(optTimer);
  var tabs = document.querySelectorAll('#rulesTabs [data-rtab]');
  for (var i = 0; i < tabs.length; i++){
    tabs[i].classList.toggle('on', tabs[i].getAttribute('data-rtab') === rulesTab);
  }
  var rp = document.getElementById('rulesPane');
  var pp = document.getElementById('permsPane');
  if (rp) rp.style.display = rulesTab === 'rules' ? '' : 'none';
  if (pp) pp.style.display = rulesTab === 'perms' ? '' : 'none';
  if (rulesTab === 'perms'){
    loadPermsSummary(false);
  }
}

function permStateText(st){
  if (st === 'bg') return T('permsStBg');
  if (st === 'cch') return T('permsStCch');
  if (st === 'fgsvc') return T('permsStFgsvc');
  if (st === 'fg') return T('permsStFg');
  if (st === 'pers') return T('permsStPers');
  return st || '';
}

function permMatchCat(it, cat){
  if (!cat) return true;
  var op = it.op || '';
  if (cat === 'bg_act') return it.state === 'bg' || it.state === 'cch' || it.state === 'fgsvc';
  if (cat === 'rejected') return !!it.rejected;
  if (cat === 'wake') return op === 'WAKE_LOCK' || op === 'RUN_IN_BACKGROUND' || op === 'RUN_ANY_IN_BACKGROUND' || op === 'START_FOREGROUND' || op === 'SCHEDULE_EXACT_ALARM';
  if (cat === 'loc') return op === 'FINE_LOCATION' || op === 'COARSE_LOCATION';
  if (cat === 'clip') return op === 'READ_CLIPBOARD';
  if (cat === 'av') return op === 'CAMERA' || op === 'RECORD_AUDIO';
  if (cat === 'overlay') return op === 'SYSTEM_ALERT_WINDOW';
  return true;
}

function renderPermsSummary(){
  var box = document.getElementById('permsList');
  var sum = document.getElementById('permsSum');
  if (!box) return;
  if (!adbOk){
    if (sum) sum.textContent = '';
    box.innerHTML = '<div class="his-empty">' + T('tAdbOff') + '</div>';
    return;
  }
  if (permsBusy && !permsData){
    if (sum) sum.textContent = '';
    box.innerHTML = '<div class="panel-loading">' + T('permsLoading') + '</div>';
    return;
  }
  var items = permsData || [];
  var qEl = document.getElementById('permsQ');
  var q = qEl ? qEl.value.trim().toLowerCase() : '';
  var filtered = [];
  for (var i = 0; i < items.length; i++){
    var it = items[i];
    if (!permMatchCat(it, permsCat)) continue;
    if (q){
      var nm = (it.label || '').toLowerCase();
      var pk = (it.pkg || '').toLowerCase();
      var opLb = (T('op_' + it.op) || it.op || '').toLowerCase();
      if (nm.indexOf(q) < 0 && pk.indexOf(q) < 0 && opLb.indexOf(q) < 0) continue;
    }
    filtered.push(it);
  }
  if (sum) sum.textContent = T2('permsSumFmt', {n: filtered.length});
  if (!filtered.length){
    box.innerHTML = '<div class="his-empty">' + T('permsEmpty') + '</div>';
    return;
  }
  var html = '';
  for (var k = 0; k < filtered.length; k++){
    var r = filtered[k];
    var sf = (r.safe && SF_KEY[r.safe])
      ? '<span class="tag sf sf-' + r.safe + '">' + T(SF_KEY[r.safe]) + '</span>' : '';
    var opName = T('op_' + r.op) || r.op;
    var stTx = permStateText(r.state);
    var isBg = r.state === 'bg' || r.state === 'cch';
    var tags = '<span class="perm-tag ' + (r.rejected ? 'deny' : 'allow') + '">' + escHtml(opName) + '</span>';
    if (r.rejected){
      tags += '<span class="perm-tag deny">' + escHtml(T('permsEvRej')) + '</span>';
    }
    if (stTx){
      tags += '<span class="perm-tag' + (isBg ? ' warn' : (r.state === 'fgsvc' ? ' fg' : '')) + '">' + escHtml(stTx) + '</span>';
    }
    if (r.dur && r.dur !== '<1s'){
      tags += '<span class="perm-tag">' + escHtml(T2('opsDur', {d: r.dur})) + '</span>';
    }
    var agoTx = r.ago ? T2('permsAgoFmt', {t: r.ago}) : '';
    html += '<div class="rule-row" data-ppkg="' + escHtml(r.pkg) + '">'
          +   '<div class="rule-hd">'
          +     '<span class="rule-pkg" style="font-family:inherit;font-size:14.5px">' + escHtml(r.label || r.pkg) + '</span>'
          +     (r.system ? '<span class="rule-src">' + T('tagSystem') + '</span>' : '')
          +     sf
          +     (agoTx ? '<span class="perm-ago">' + escHtml(agoTx) + '</span>' : '')
          +   '</div>'
          +   '<div class="perm-tags">' + tags + '</div>'
          +   '<div class="pkg" style="margin-top:4px">' + escHtml(r.pkg) + (r.at ? ' · ' + escHtml(r.at) : '') + '</div>'
          + '</div>';
  }
  box.innerHTML = html;
}

function loadPermsSummary(force){
  if (!adbOk){ renderPermsSummary(); return; }
  if (permsBusy) return;
  if (permsData && !force){ renderPermsSummary(); return; }
  permsBusy = true;
  renderPermsSummary();
  fetch('/api/appopssummary', {method:'POST'})
    .then(function(r){ return r.json(); })
    .then(function(d){
      permsBusy = false;
      permsData = (d && d.ok && d.items) ? d.items : [];
      renderPermsSummary();
    })
    .catch(function(){
      permsBusy = false;
      permsData = [];
      renderPermsSummary();
    });
}

function openRules(focusDownload){
  var ac = document.getElementById('safeAutoChk');
  if (ac) ac.checked = isSafeAutoOn();
  var tc = document.getElementById('safeTagChk');
  if (tc) tc.checked = isSafeTagsOn();
  permsData = null;
  document.getElementById('rules').classList.add('show');
  setRulesTab('rules',focusDownload===true);
  loadSafetyStatus();
  loadRules(true);
}
function closeRules(){
  clearTimeout(optTimer);
  document.getElementById('rules').classList.remove('show');
  if(optDirty){optDirty=false;load(true,true);}
}
function openRuleFeedback(pkg, title, curLevel){
  var picked = (curLevel && SF_KEY[curLevel]) ? curLevel : '';
  var m = document.getElementById('modal');
  var msg = document.getElementById('modal-msg');
  var cancel = document.getElementById('modal-cancel');
  var ok = document.getElementById('modal-ok');
  document.getElementById('modal-opt').style.display = 'none';
  msg.innerHTML =
    '<div class="info-title" style="margin:0 0 4px">' + T('sfFbTitle') + '</div>'
    + '<div class="sf-pkg" style="margin-bottom:8px"><span class="sf-pkg-id">' + escHtml(title)
    + (title !== pkg ? ' · ' + escHtml(pkg) : '') + '</span></div>'
    + '<div style="font-size:12px;color:var(--ink2)">' + T('sfFbLvLabel') + '</div>'
    + '<div class="fb-lv" id="fbLvBar">'
    +   '<button type="button" data-fblv="u">' + T('sfU') + '</button>'
    +   '<button type="button" data-fblv="e">' + T('sfE') + '</button>'
    +   '<button type="button" data-fblv="a">' + T('sfA') + '</button>'
    +   '<button type="button" data-fblv="r">' + T('sfR') + '</button>'
    + '</div>'
    + '<textarea class="fb-ta" id="fbText" rows="4" maxlength="400" placeholder="' + escHtml(T('sfFbPh')) + '"></textarea>'
    + '<div class="fb-note">' + T('sfFbNote') + '</div>';
  var bar = document.getElementById('fbLvBar');
  function syncLv(){
    var bs = bar ? bar.querySelectorAll('[data-fblv]') : [];
    for (var i = 0; i < bs.length; i++){
      bs[i].classList.toggle('on', bs[i].getAttribute('data-fblv') === picked);
    }
  }
  syncLv();
  if (bar) bar.onclick = function(e){
    var b = e.target.closest('[data-fblv]');
    if (!b) return;
    var v = b.getAttribute('data-fblv');
    picked = (picked === v) ? '' : v;
    syncLv();
  };
  cancel.style.display = '';
  cancel.style.flex = '1';
  cancel.disabled = false;
  cancel.textContent = T('cancel');
  ok.style.flex = '2';
  ok.disabled = false;
  ok.textContent = T('sfFbSubmit');
  m.classList.add('show');
  cancel.onclick = function(){ m.classList.remove('show'); };
  ok.onclick = function(){
    var ta = document.getElementById('fbText');
    var note = ta ? ta.value.trim() : '';
    if (note.length < 2){ toast(T('sfFbShort')); return; }
    ok.disabled = true;
    cancel.disabled = true;
    ok.textContent = T('sfFbSending');
    fetch('/api/safetyfeedback', {method:'POST', headers:{'Content-Type':'application/json'},
          body: JSON.stringify({pkg: pkg, label: title, level: picked, note: note, lang: lang() === 'en' ? 'en' : 'zh'})})
      .then(function(r){ return r.json(); })
      .then(function(res){
        ok.disabled = false;
        cancel.disabled = false;
        ok.textContent = T('sfFbSubmit');
        if (res && res.ok){
          m.classList.remove('show');
          toast(T('sfFbOk'), 3200);
        } else {
          var em = (res && res.msg === 'rate_limited') ? T('sfFbLimit')
                 : T2('sfFbFail', {m: (res && res.msg) || T('tUnknown')});
          toast(em, 3600);
        }
      })
      .catch(function(err){
        ok.disabled = false;
        cancel.disabled = false;
        ok.textContent = T('sfFbSubmit');
        toast(T2('sfFbFail', {m: String(err)}), 3600);
      });
  };
}
var curInfoPkg = '', curInfoLv = '';

function sfExCardHtml(ex, exLv){
  var exTag = exLv ? '<span class="tag sf sf-' + exLv + '">' + T(SF_KEY[exLv]) + '</span>' : '';
  var exRom = ex.rom ? '<span class="sf-ex-rom">' + escHtml(ex.rom) + '</span>' : '';
  return '<div class="sf-ex">'
    + '<div class="sf-ex-hd"><span class="sf-ex-pill">' + T('sfExTag') + '</span>' + exTag + exRom + '</div>'
    + '<div class="sf-ex-desc">' + escHtml(ex.desc) + '</div>'
    + '</div>';
}

function sfApplyLevel(lv, lvTitle){
  var tag = document.getElementById('sfLvTag');
  if (tag && SF_KEY[lv]){ tag.className = 'tag sf sf-' + lv; tag.textContent = T(SF_KEY[lv]); }
  var lt = document.getElementById('sfLvTitle');
  if (lt && lvTitle) lt.textContent = '· ' + lvTitle;
  var adv = document.getElementById('sfAdvice');
  if (adv){ adv.className = 'sf-adv' + (lv === 'u' ? ' u' : ''); adv.textContent = T('sfAdv' + lv.toUpperCase()); }
}

function applyExclusiveListLevel(pkg, exLv){
  if (!pkg || !exLv || !SF_KEY[exLv]) return;
  for (var i = 0; i < apps.length; i++){
    if (apps[i].pkg === pkg && apps[i].safe !== 'u') apps[i].safe = exLv;
  }
  var rows = document.querySelectorAll('li[data-pkg]');
  for (var j = 0; j < rows.length; j++){
    if (rows[j].getAttribute('data-pkg') !== pkg) continue;
    var tag = rows[j].querySelector('.tag.sf');
    if (tag){
      tag.className = 'tag sf sf-' + exLv;
      tag.textContent = T(SF_KEY[exLv]);
    }
    break;
  }
}

function loadExclusiveCard(pkg, title, hasPub, baseLv, baseSource){
  fetch('/api/safetyexinfo', {method:'POST', headers:{'Content-Type':'application/json'},
        body: JSON.stringify({pkg: pkg, lang: lang() === 'en' ? 'en' : 'zh'})})
    .then(function(r){ return r.json(); })
    .then(function(d){
      var modal = document.getElementById('modal');
      if (curInfoPkg !== pkg || !modal || !modal.classList.contains('show')) return;
      if (d && d.msg === 'version_too_old') {
        toast(T('safeSyncVersionOld'), 4500);
        return;
      }
      if (!d || !d.ok || !d.exclusive || !d.exclusive.desc) return;
      var ex = d.exclusive;
      var exLv = (ex.level && SF_KEY[ex.level]) ? ex.level : '';
      var slot = document.getElementById('sfExSlot');
      if (slot) slot.innerHTML = sfExCardHtml(ex, exLv);
      var currentLv = curInfoLv || baseLv;
      var levelTag = document.getElementById('sfLvTag');
      if (levelTag){
        if (levelTag.classList.contains('sf-u')) currentLv = 'u';
        else if (levelTag.classList.contains('sf-e')) currentLv = 'e';
        else if (levelTag.classList.contains('sf-a')) currentLv = 'a';
        else if (levelTag.classList.contains('sf-r')) currentLv = 'r';
      }
      if (exLv && currentLv !== 'u'){
        curInfoLv = exLv;
        sfApplyLevel(exLv, T('sfTitle' + exLv.toUpperCase()));
        var src = document.getElementById('sfSrcLine');
        if (src) src.textContent = T('sfSrcEx') + T('sfSrcTail');
        applyExclusiveListLevel(pkg, exLv);
      }
    })
    .catch(function(){});
}

function openSafetyInfo(pkg, allowEx){
  var app = null;
  for (var i = 0; i < apps.length; i++){ if (apps[i].pkg === pkg){ app = apps[i]; break; } }
  var title = app ? app.label : pkg;
  fetch('/api/safetyinfo', {method:'POST', headers:{'Content-Type':'application/json'},
        body: JSON.stringify({pkg: pkg, lang: lang() === 'en' ? 'en' : 'zh', ex: allowEx ? 1 : 0})})
    .then(function(r){ return r.json(); })
    .then(function(d){
      var hasPub = !!(d && d.ok && d.level && SF_KEY[d.level]);
      var lv = hasPub ? d.level : ((app && app.system) ? 'e' : 'a');
      var up = lv.toUpperCase();
      var lvTitle = hasPub ? T('sfTitle' + up) : T('sfUnlistedTitle');
      var srcMap = {
        runtime_home: 'sfSrcHome', runtime_ime: 'sfSrcIme', builtin: 'sfSrcBuiltin',
        web_daily: 'sfSrcWebDaily', uad: 'sfSrcUad', telemetry: 'sfSrcTelemetry',
        unicanta: 'sfSrcUnicanta', curated: 'sfSrcCurated', dict: 'sfSrcDict'
      };
      var srcKey = hasPub ? (srcMap[d.source] || 'sfSrcDict') : 'sfSrcUnknown';
      var pubHtml = hasPub
                  ? '<div class="sf-desc">' + escHtml(d.desc || T('sfEmpty')) + '</div>'
                  : '<div class="sf-desc">' + escHtml(T('sfUnlistedDesc')) + '</div>';
      curInfoPkg = pkg;
      curInfoLv = lv;
      askInfo(
        '<div class="sf-hd">'
        + '<div class="sf-hd-l">'
        +   '<span class="info-title" style="margin:0">' + escHtml(title) + '</span>'
        +   '<span class="tag sf sf-' + lv + '" id="sfLvTag">' + T(SF_KEY[lv]) + '</span>'
        + '</div>'
        + '<span class="sf-ref">' + T('sfRefBadge') + '</span>'
        + '</div>'
        + '<div class="sf-pkg"><span class="sf-pkg-id">' + escHtml(pkg) + '</span>'
        +   '<span class="sf-pkg-lv" id="sfLvTitle">· ' + lvTitle + '</span></div>'
        + pubHtml
        + '<div id="sfExSlot"></div>'
        + '<div class="sf-adv' + (lv === 'u' ? ' u' : '') + '" id="sfAdvice">' + T('sfAdv' + up) + '</div>'
        + '<div class="sf-src" id="sfSrcLine">' + T(srcKey) + T('sfSrcTail') + '</div>'
      );
      // 「知道了」左侧加「反馈」按钮，长度比例 1:2（比「知道了」小一倍）
      var cancel = document.getElementById('modal-cancel');
      var ok = document.getElementById('modal-ok');
      cancel.style.display = '';
      cancel.style.flex = '1';
      cancel.textContent = T('sfFbBtn');
      ok.style.flex = '2';
      cancel.onclick = function(){ openRuleFeedback(pkg, title, curInfoLv || ''); };
      if (allowEx) loadExclusiveCard(pkg, title, hasPub, lv, d.source || '');
    })
    .catch(function(){ toast(T('tUnknown')); });
}
(function(){
  var sb = document.getElementById('safeSyncBtn');
  var cb = document.getElementById('safeClrBtn');
  var ac = document.getElementById('safeAutoChk');
  var tc = document.getElementById('safeTagChk');
  var rq = document.getElementById('rulesQ');
  var rb = document.getElementById('rulesBar');
  var rl = document.getElementById('rulesList');
  var ri = document.getElementById('rulesInfo');
  var rt = document.getElementById('rulesTabs');
  var pq = document.getElementById('permsQ');
  var pb = document.getElementById('permsBar');
  var pl = document.getElementById('permsList');
  var pref = document.getElementById('permsRefBtn');
  if (pref) pref.addEventListener('click', function(){
    permsData = null;
    loadPermsSummary(true);
  });
  if (ri) ri.addEventListener('keydown',function(e){
    if(e.key==='Enter'||e.key===' '){e.preventDefault();ri.click();}
  });
  if (ri) ri.addEventListener('click', function(){
    if(rulesTab==='opt')return;
    var card = document.getElementById('rulesCard');
    if (!card) return;
    var show = card.style.display === 'none';
    showRulesCard(show);
    try{localStorage.setItem('rulesCardCollapsed',show?'0':'1');}catch(e){}
    if (show) loadSafetyStatus();
  });
  if (rt) rt.addEventListener('click', function(e){
    var b = e.target.closest('[data-rtab]');
    if (!b) return;
    setRulesTab(b.getAttribute('data-rtab'));
  });
  if (pq) pq.addEventListener('input', renderPermsSummary);
  if (pb) pb.addEventListener('click', function(e){
    var b = e.target.closest('[data-pcat]');
    if (!b) return;
    permsCat = b.getAttribute('data-pcat') || '';
    var all = pb.querySelectorAll('[data-pcat]');
    for (var i = 0; i < all.length; i++){
      all[i].classList.toggle('on', (all[i].getAttribute('data-pcat') || '') === permsCat);
    }
    renderPermsSummary();
  });
  if (pl) pl.addEventListener('click', function(e){
    var row = e.target.closest('[data-ppkg]');
    if (!row) return;
    openAppOps(row.getAttribute('data-ppkg'));
  });
  if (ac){
    ac.checked = isSafeAutoOn();
    ac.addEventListener('change', function(){
      localStorage.setItem(SAFE_AUTO, ac.checked ? '1' : '0');
      toast(ac.checked ? T('safeAutoOn') : T('safeAutoOff'));
    });
  }
  if (tc){
    tc.checked = isSafeTagsOn();
    tc.addEventListener('change', function(){
      localStorage.setItem(SAFE_TAGS, tc.checked ? '1' : '0');
      toast(tc.checked ? T('safeShowTagsOn') : T('safeShowTagsOff'));
      render();
    });
  }
  if (sb) sb.addEventListener('click', function(){
    if (safeBusy) return;
    safeBusy = true;
    sb.disabled = true;
    sb.textContent = T('safeSyncing');
    if (cb) cb.disabled = true;
    fetch('/api/safetysync', {method:'POST', headers:{'Content-Type':'application/json'},
          body: JSON.stringify({})})
      .then(function(r){ return r.json(); })
      .then(function(d){
        safeBusy = false;
        if (d && d.ok){
          // 更新/确认成功后记录本次时间，作为 7 天自动检查周期起点
          localStorage.setItem(SAFE_LAST, String(Date.now()));
          toast(d.up_to_date
            ? T2('safeSyncSame', {n: d.count || 0, ex: safeExCount >= 0 ? safeExCount : '—'})
            : T2('safeSyncOk', {n: d.count || 0, ex: safeExCount >= 0 ? safeExCount : '—', kb: d.size_kb || 0}), 3600);
          loadSafetyStatus();
          if (document.getElementById('rules').classList.contains('show')) loadRules(true);
          if (adbOk) load(true);
        } else {
          var em = (d && d.msg === 'version_too_old')
            ? T('safeSyncVersionOld')
            : ((d && d.msg === 'installed_snapshot_incomplete')
              ? T('safeSyncIncomplete')
              : ((d && d.msg === 'no_local_matches')
                ? T('safeSyncNone')
                : T2('safeSyncFail', {m: (d && d.msg) || T('tUnknown')})));
          toast(em, 4500);
          loadSafetyStatus();
        }
      })
      .catch(function(e){
        safeBusy = false;
        toast(T2('safeSyncFail', {m: String(e)}), 4500);
        loadSafetyStatus();
      });
  });
  if (cb) cb.addEventListener('click', function(){
    if (safeBusy) return;
    safeBusy = true;
    fetch('/api/safetysync', {method:'POST', headers:{'Content-Type':'application/json'},
          body: JSON.stringify({clear: true})})
      .then(function(r){ return r.json(); })
      .then(function(){
        safeBusy = false;
        localStorage.removeItem(SAFE_LAST);
        toast(T('safeCleared'), 3000);
        loadSafetyStatus();
        if (document.getElementById('rules').classList.contains('show')) loadRules(true);
        if (adbOk) load(true);
      })
      .catch(function(){ safeBusy = false; loadSafetyStatus(); });
  });
  if (rq) rq.addEventListener('input', function(){
    if (rulesQTimer) clearTimeout(rulesQTimer);
    rulesQTimer = setTimeout(function(){ loadRules(true); }, 180);
  });
  if (rb) rb.addEventListener('click', function(e){
    var b = e.target.closest('[data-rlv]');
    if (!b) return;
    rulesLevel = b.getAttribute('data-rlv') || '';
    loadRules(true);
  });
  if (rl){
    rl.addEventListener('scroll', function(){
      if (rulesHasMore && !rulesLoading
          && this.scrollTop + this.clientHeight > this.scrollHeight - 400){
        loadRules(false);
      }
    }, {passive:true});
    rl.addEventListener('click', function(e){
      var row = e.target.closest('[data-rpkg]');
      if (!row) return;
      openSafetyInfo(row.getAttribute('data-rpkg'), false);
    });
  }
  /* 规则已手动更新过至少 1 次后，每 7 天静默检查 1 次；
     无论成功、已是最新还是网络失败，均立刻推进到下个 7 天周期，不重复重试打扰。 */
  setTimeout(function(){
    if (!isSafeAutoOn() || safeBusy || optBusy || (rulesTab==='opt'&&document.getElementById('rules').classList.contains('show'))) return;
    var WEEK = 7 * 24 * 3600 * 1000;
    loadSafetyStatus(function(st){
      if (!st || !st.ok || !st.downloaded) return;
      var last = parseInt(localStorage.getItem(SAFE_LAST) || '0', 10);
      if (!last){
        localStorage.setItem(SAFE_LAST, String(Date.now()));
        return;
      }
      if (Date.now() - last < WEEK) return;
      // 立刻落盘时间戳：即使本次断网或超时，也等下个 7 天再查，不复查
      localStorage.setItem(SAFE_LAST, String(Date.now()));
      safeBusy = true;
      fetch('/api/safetysync', {method:'POST', headers:{'Content-Type':'application/json'},
            body: JSON.stringify({})})
        .then(function(r){ return r.json(); })
        .then(function(d){
          safeBusy = false;
          if (d && d.ok && !d.up_to_date){
            loadSafetyStatus();
            if (document.getElementById('rules').classList.contains('show')) loadRules(true);
            if (adbOk) load(true);
          }
        })
        .catch(function(){ safeBusy = false; });
    });
  }, 8500);
})();

/* 状态胶囊：固定放右下角，显示 正常 / 已限制 / 已归档（或已暂停） */
var policyEpoch=0, policyWrites=0, policyScan=0;
function policyText(zh,en){return lang()==='en'?en:zh;}
function restrictionReason(r){
  switch(r){
    case 'scopeUnavailable':return policyText('未能确认仅对该应用生效，请查看权限详情','Package isolation could not be verified. Check permissions.');
    case 'systemUid':return policyText('与系统共用身份，无法单独限制后台','Shares the system UID. Separate limits are unavailable.');
    case 'phoneUid':return policyText('与电话服务共用身份，无法单独限制后台','Shares the phone UID. Separate limits are unavailable.');
    case 'sharedUid':return policyText('与其他应用共用身份，无法单独限制后台','Shares a UID with other apps. Separate limits are unavailable.');
    case 'systemScope':return policyText('系统保留或其他用户的应用，无法单独限制','Reserved or other-profile app. Separate limits are unavailable.');
    case 'installChanged':return policyText('安装信息已变化，原记录无法直接使用','Installation changed. The saved settings no longer match.');
    case 'identity':case 'unverifiedIdentity':return policyText('无法确认应用身份，已跳过','Could not verify app identity. Skipped.');
  }
  return '';
}
function policyLabel(k){
  var labels={
    fg_limited:['仅限前台服务','FGS limited'],
    limited:['后台已受限','Restricted'],partial:['部分限制','Partial'],
    external:['后台受限','Restricted'],legacy:['旧版记录','Earlier record'],
    pending:['状态未读回','Status unavailable'],unknown:['状态未知','Unknown'],settings:['由系统管理','Managed by Android'],
    conflict:['设置冲突','Conflict'],changed:['策略变化','Changed'],
    restored:['已按原值恢复','Restored'],clear:['未见限制','Clear']
  };
  return (labels[k]||labels.unknown)[lang()==='en'?1:0];
}
function invalidatePolicy(){
  policyEpoch++;
  try{localStorage.removeItem(CACHE_KEY);}catch(e){}
}
function beginPolicy(){policyWrites++;invalidatePolicy();}
function endPolicy(){policyWrites=Math.max(0,policyWrites-1);invalidatePolicy();updateActions();}
function policyRow(a){
  var label=a.restricted ? T('tagRestricted')
      : a.managed ? policyText('有记录','Recorded')
      : '—';
  return '<span role="button" class="tag'+(a.restricted?' w':'')+'" data-policy="'+escHtml(a.pkg)+'">'+escHtml(label)+'</span>';
}
function policyCard(p){
  var h='<div class="op-sec">'+policyText('后台限制体检','Background check')+'</div>';
  if(restrictionReason(p.reason))h+='<div class="op-tm">'+restrictionReason(p.reason)+'</div>';
  h+='<div class="op-row"><div class="op-l"><div class="op-nm">'+policyLabel(p.state)+'</div><div class="op-tm">'+
       policyText('系统等级 ','System ')+escHtml(lang()==='zh'?({background_restricted:'后台受限',adaptive_bucket:'自适应',restricted_bucket:'受限分组',exempted:'豁免',unrestricted:'无限制',hibernation:'休眠'}[p.level]||'未知'):p.level)+' · '+policyText('待机组 ','Bucket ')+escHtml(p.bucket)+
       ' · '+policyText('白名单 ','Allowlist ')+escHtml(lang()==='zh'?({user:'用户',system:'系统',no:'否'}[p.white]||'未知'):p.white)+'</div></div></div>';
  var keys=['RUN_ANY_IN_BACKGROUND','RUN_IN_BACKGROUND','START_FOREGROUND','WAKE_LOCK'];
  keys.forEach(function(k){
    h+='<div class="op-row"><div class="op-l"><div class="op-nm">'+escHtml(T('op_'+k))+'</div><div class="op-tm">'+
        policyText('包级 ','Package ')+escHtml(lang()==='zh'&&p[k]!=='?'?opModeText(p[k]):p[k+'Pkg']||p[k])+(p[k+'Uid']?' · UID '+escHtml(p[k+'Uid']):'')+'</div></div></div>';
  });
  if(!p.reason&&(p.legacy||p.state==='legacy'||p.state==='external'||p.state==='conflict')){
    h+='<div class="op-sec">'+policyText('未找到可直接还原的原值。解限时只尝试恢复明确受限的后台运行项。','No restorable baseline. Only confirmed background blocks are eligible for a reset.')+'</div>';
  }
  return h+'<div class="op-tm">'+new Date(p.at).toLocaleTimeString()+' · '+policyText('只读核验','Read only')+'</div>';
}
function policyRead(pkg){
  return fetch('/api/policycheck',{method:'POST',body:JSON.stringify({pkg:pkg})})
    .then(function(r){return r.json();}).then(function(p){if(!p||!p.ok||p.pkg!==pkg)throw Error('check');return p;});
}
function policyDetails(pkg){
  var id=++policyScan;
  showAlert(appLabelOf(pkg),T('opsLoading'));
  policyRead(pkg).then(function(p){
    if(id!==policyScan)return;
    var body=document.getElementById('alertBody');
    if(document.getElementById('alertTitle').textContent!==appLabelOf(pkg))return;
    body.innerHTML=policyCard(p)+'<div class="choice-btns"><button class="choice-btn" id="polAgain">'+policyText('系统设置','App settings')+'</button><button class="choice-btn" id="polOps">'+T('opsTitle')+'</button></div>';
    var again=document.getElementById('polAgain');
    again.onclick=function(){openPolicySettings(pkg);};
    document.getElementById('polOps').onclick=function(){openAppOps(pkg);};
  }).catch(function(){if(id===policyScan)showAlert(appLabelOf(pkg),policyLabel('unknown'));});
}
function canUndoPolicy(a){
  return !a.frozen && (a.restricted || (HAS_BRIDGE && (a.managed || a.policy==='partial')));
}
function openPolicySettings(pkg){
  if(!HAS_BRIDGE)return;
  return fetch('/api/policysettings',{method:'POST',body:JSON.stringify({pkg:pkg})})
    .then(function(r){return r.json();}).then(function(d){if(!d||!d.ok)throw Error('settings');return true;})
    .catch(function(){toast(policyText('请在系统设置中打开该应用详情','Open app info in Android settings'),3000);return false;});
}
var restoreReturn=false,restoreCheck=0;
function restoreHelp(d){
  var blocked=d.fail.filter(function(p){return d.results&&d.results[p]&&d.results[p].openSettings;});
  if(!blocked.length)return;
  var tx=policyText;
  showAlert(tx('部分应用未还原','Restore incomplete'),
    tx('可在应用详情中查看能否启用。若由其他工具或管理员控制，请由原工具或管理员解除。返回后自动刷新。',
       'Check app settings for Enable. If another tool or administrator controls the app, ask them to release it. The list refreshes on return.'));
  var panel=document.createElement('div');
  panel.className='choice-btns';panel.id='restoreHelp';
  blocked.forEach(function(pkg){
    var b=document.createElement('button');
    b.className='choice-btn';b.dataset.pkg=pkg;b.style.wordBreak='break-word';
    var why=d.results[pkg].reason;
    var label={hidden:tx('仍隐藏','Hidden'),manager:tx('其他管理方暂停','Managed suspension'),
      suspended:tx('仍暂停','Suspended'),enable:tx('仍停用','Disabled'),
      missing:tx('未找到可还原的系统包','No system copy'),baseline:tx('原设置未恢复','Original settings pending')};
    b.textContent=appLabelOf(pkg)+' · '+(label[why]||tx('未确认','Unconfirmed'))+' · '+tx('设置','Settings');
    b.onclick=function(){
      restoreReturn=true;
      openPolicySettings(pkg).then(function(ok){if(!ok)restoreReturn=false;});
    };
    panel.appendChild(b);
  });
  document.getElementById('alertBody').appendChild(panel);
}
function checkRestoreHelp(d,rev){
  if(!restoreCheck||rev<restoreCheck||!d.adb_ok||d.cached)return;
  restoreCheck=0;
  var panel=document.getElementById('restoreHelp');
  if(!panel||!document.getElementById('alert').classList.contains('show'))return;
  var restored=new Set(d.apps.filter(function(a){return a.frozen===false&&!a.suspended;}).map(function(a){return a.pkg;}));
  Array.prototype.slice.call(panel.children).forEach(function(b){
    if(restored.has(b.dataset.pkg)){keep.delete(b.dataset.pkg);panel.removeChild(b);}
  });
  saveKeep();
  if(!panel.children.length)document.getElementById('alert').classList.remove('show');
}
function policySummary(d,failed,undo){
  var unknown=0,notChanged=0,protectedCount=0;
  if(!undo&&!d.ok&&failed.length===1){
    var why=restrictionReason(d.results[failed[0]].reason);
    if(why)return why;
  }
  failed.forEach(function(p){
    var r=d.results[p];
    if(!undo&&restrictionReason(r.reason))protectedCount++;
    else if(r.state==='pending'||r.state==='unknown'||r.state==='partial')unknown++;
    else notChanged++;
  });
  var parts=[];
  if(d.ok)parts.push(policyText((undo?'已解限 ':'已限制 ')+d.ok+' 个',d.ok+(undo?' restored':' restricted')));
  if(unknown)parts.push(policyText('未能确认结果 '+unknown+' 个',unknown+' unconfirmed'));
  if(protectedCount)parts.push(policyText('因身份限制跳过 '+protectedCount+' 个',protectedCount+' skipped for identity checks'));
  if(notChanged)parts.push(policyText('未完成 '+notChanged+' 个',notChanged+' incomplete'));
  return parts.join(' · ');
}
function checkedBatch(d,pkgs,policy){
  if(!d||(HAS_BRIDGE&&d.adb_ok!==true)||d.adb_ok===false||d.bridgeError||!Number.isInteger(d.ok)||d.ok<0||!Array.isArray(d.fail))return false;
  var req=new Set(pkgs),bad=new Set(d.fail);
  if(req.size!==pkgs.length||bad.size!==d.fail.length||d.ok+bad.size!==req.size)return false;
  if(!d.fail.every(function(p){return req.has(p);}))return false;
  return !policy||!HAS_BRIDGE||!!(d.results&&pkgs.every(function(p){
    var r=d.results[p];
    return r&&(!r.ok||r.state==='limited'||r.state==='partial'||r.state==='restored'||r.state==='fg_limited')&&typeof r.ok==='boolean'&&r.ok===!bad.has(p)&&typeof r.state==='string';
  }));
}
function stateTag(a){
  if(a.unverified)return '<span class="tag">'+policyText('上次记录','Cached')+'</span>';
  if(a.frozen&&a.awake)return '<span class="tag w">'+policyText('临时唤醒','Awake')+'</span>';
  if(a.frozen&&a.disabledOnly)return '<span class="tag w">'+(a.disabledOnly===4?policyText('按需启用','On demand'):policyText('已停用','Disabled'))+'</span>';
  return a.frozen ? '<span class="tag f">' + T(a.suspended ? 'tagSuspended' : 'tagArchived') + '</span>'
      : a.policy ? policyRow(a) : (a.restricted ? '<span class="tag w">' + T('tagRestricted') + '</span>'
      : '<span class="tag">' + T('tagNormal') + '</span>');
}

/* 选中态：定位按钮自动变为「分享 APK」按钮（任意应用均可提取分享）；未选中态维持原有桌面定位按钮 */
function rowActionBtnHtml(a, on){
  if (on && HAS_BRIDGE){
    return '<span class="share-apk-btn" data-share-apk="' + a.pkg + '" role="button" aria-label="share apk">'
      + '<svg viewBox="0 0 24 24" aria-hidden="true">'
      +   '<circle cx="18" cy="5" r="3"/><circle cx="6" cy="12" r="3"/><circle cx="18" cy="19" r="3"/>'
      +   '<line x1="8.59" y1="13.51" x2="15.42" y2="17.49"/>'
      +   '<line x1="15.41" y1="6.51" x2="8.59" y2="10.49"/>'
      + '</svg>'
      + '</span>';
  }
  var canLocate = a.launcher && (a.idx_ready ? !!a.in_index : true);
  return canLocate
      ? '<span class="loc-btn" data-loc="' + a.pkg + '" role="button" aria-label="locate">'
      +   '<svg viewBox="0 0 24 24" aria-hidden="true">'
      +     '<path d="M12 21.5c0 0-7-6.2-7-11a7 7 0 1 1 14 0c0 4.8-7 11-7 11z"/>'
      +   '</svg>'
      + '</span>'
      : '';
}

function syncRowActionBtn(li, pkg, on){
  if (!li) return;
  var a = null;
  for (var i = 0; i < apps.length; i++){ if (apps[i].pkg === pkg){ a = apps[i]; break; } }
  if (!a) return;
  var old = li.querySelector('.loc-btn, .share-apk-btn');
  if (old) old.remove();
  var html = rowActionBtnHtml(a, on);
  if (!html) return;
  var nm = li.querySelector('.name .nm');
  if (nm) nm.insertAdjacentHTML('afterend', html);
}

/* 单行模板 */
function rowHtml(a){
  var on = keep.has(a.pkg);
  var cls = 'li' + (a.frozen ? ' frozen' : (a.restricted ? ' restricted' : ''))
          + (on ? ' on' : '');
  var aotOn = aotDone.has(aotKey(a));
  var actBtn = rowActionBtnHtml(a, on);
  return '<li class="' + cls + '" data-pkg="' + a.pkg + '">'
       +  '<span class="chk">' + (on ? '✓' : '') + '</span>'
       +  '<div class="row-body">'
       +    '<div class="row-top">'
       +      '<div class="name"><span class="nm">' + escHtml(a.label) + '</span>'
       +        actBtn
       +        sysTag(a)
       +        safeTag(a)
       +      '</div>'
       +      '<div class="rt-top">'
       +        (a.pss > 0 ? '<span class="kill-x" data-kill="' + a.pkg + '">×</span>' : '')
       +        '<span class="aot-lb">AOT</span>'
       +        '<span class="aot-sw' + (aotOn ? ' on' : '')
       +          ((aotBusy && aotPkg === a.pkg) ? ' busy' : '') + '" data-pkg="' + a.pkg
       +          '" data-aot="' + (aotOn ? '1' : '0') + '"><i class="fill"></i><b class="pct"></b></span>'
       +      '</div>'
       +    '</div>'
       +    '<div class="row-bot">'
       +      '<div class="bot-l"><div class="pkg">' + a.pkg + '</div>' + subline(a) + '</div>'
       +      stateTag(a)
       +    '</div>'
       +  '</div></li>';
}

/* 增量渲染：一次只铺 CHUNK 行，滚到底部再接着铺。
   以前是一次性 innerHTML 598 行 —— 那一下要排版一张 4 万像素高的长表，
   Chromium 的栅格化内存会瞬间冲到 400MB 以上（实测启动峰值 442MB）。
   分批之后初始只铺几十行，峰值大幅下降，滚动体验也更好。 */
var shownList = [];
var renderedCount = 0;
var CHUNK = 40;

// Only visible rows own an image. Serialize reads and discard stale callbacks after a redraw.
var resetListPics=(function(){
  var list=document.getElementById('list'),toggle=document.getElementById('listPics');
  var cache=new Map(),visible=new Set(),generation=0,pending=false,timer=0;
  toggle.checked=localStorage.getItem('listPics')!=='0';
  function paint(row,data){
    row.classList.toggle('no-pic',!data);
    if(data)row.style.setProperty('--pic','url(data:image/png;base64,'+data+')');
    else row.style.removeProperty('--pic');
  }
  function pump(){
    if(!toggle.checked||document.hidden)return;
    var next;
    visible.forEach(function(row){
      if(!list.contains(row)){visible.delete(row);return;}
      if(row.style.getPropertyValue('--pic')||row.classList.contains('no-pic'))return;
      var pkg=row.getAttribute('data-pkg');
      if(cache.has(pkg))paint(row,cache.get(pkg));
      else if(!next)next=pkg;
    });
    if(!next||pending||timer)return;
    pending=true;
    var token=generation;
    window.__listIcon(next).catch(function(){return '';}).then(function(data){
      pending=false;
      if(token===generation){
        if(cache.size>=32)cache.delete(cache.keys().next().value);
        if(typeof data==='string'&&data)cache.set(next,data);
        else visible.forEach(function(row){if(row.getAttribute('data-pkg')===next)paint(row,'');});
      }
      pump();
    });
  }
  function later(){
    clearTimeout(timer);
    timer=setTimeout(function(){timer=0;pump();},75);
  }
  var observer=window.IntersectionObserver&&new IntersectionObserver(function(items){
    items.forEach(function(x){
      var row=x.target;
      if(x.intersectionRatio>0&&list.contains(row))visible.add(row);
      else{visible.delete(row);row.style.removeProperty('--pic');}
    });
    pump();
  },{root:list});
  function observe(row){
    if(row.nodeType===1&&row.hasAttribute('data-pkg'))observer.observe(row);
  }
  var changes=new MutationObserver(function(records){
    records.forEach(function(m){
      Array.prototype.forEach.call(m.removedNodes,function(row){
        if(row.nodeType===1){observer.unobserve(row);visible.delete(row);}
      });
      Array.prototype.forEach.call(m.addedNodes,observe);
    });
  });
  function reset(){
    generation++;cache.clear();visible.clear();
    var on=!!(toggle.checked&&observer&&window.__listIcon);
    list.classList.toggle('pics',on);
    changes.disconnect();
    if(observer)observer.disconnect();
    Array.prototype.forEach.call(list.children,function(row){
      row.style.removeProperty('--pic');row.classList.remove('no-pic');
      if(on)observe(row);
    });
    list.removeEventListener('scroll',later);
    if(on){
      changes.observe(list,{childList:true});
      list.addEventListener('scroll',later,{passive:true});
      later();
    }
  }
  toggle.onchange=function(){localStorage.setItem('listPics',this.checked?'1':'0');reset();};
  document.addEventListener('visibilitychange',pump);
  reset();
  return reset;
})();

function grpHdrHtml(g){
  var isF = g._grp === 'frozen';
  var tagCls = isF ? 'tag f' : 'tag w';
  var title = g._grp==='disabled'?policyText('已停用','Disabled'):T(isF ? 'tagArchived' : 'tagRestricted');
  var selHtml = g.sel > 0 ? '<span class="grp-sel">' + T2('grpSel', {n: g.sel}) + '</span>' : '';
  return '<li class="grp-hdr ' + (isF ? 'grp-frozen' : 'grp-restricted') + (g.open ? ' open' : '')
       + '" data-grp="' + g._grp + '" role="button" aria-expanded="' + (g.open ? 'true' : 'false') + '">'
       + '<div class="grp-l"><span class="' + tagCls + '">' + title + '</span>'
       + '<span class="grp-cnt">' + T2('grpCount', {n: g.count}) + '</span>' + selHtml + '</div>'
       + '<svg class="grp-chev" viewBox="0 0 24 24" fill="none" stroke="currentColor"'
       + ' stroke-width="2.4" stroke-linecap="round" stroke-linejoin="round" aria-hidden="true">'
       + '<path d="M9 5l7 7-7 7"/></svg></li>';
}

function appendMore(){
  if (renderedCount >= shownList.length) return;
  var list = document.getElementById('list');
  var end = Math.min(renderedCount + CHUNK, shownList.length);
  var html = '';
  for (; renderedCount < end; renderedCount++){
    var it = shownList[renderedCount];
    html += it._grp ? grpHdrHtml(it) : rowHtml(it);
  }
  list.insertAdjacentHTML('beforeend', html);
}

function render(){
  var q = document.getElementById('q').value.trim().toLowerCase();
  var list = document.getElementById('list');
  var filtered = apps.filter(function(a){
    return !q || a.pkg.toLowerCase().indexOf(q) >= 0 || a.label.toLowerCase().indexOf(q) >= 0;
  });
  if (sortMode === 'default' && !q){
    // 默认排序下将「已归档」与「已限制」分别折叠；展开/折叠状态持久记住，刷新列表不重置
    var gF = [], gR = [], gN = [], gD=[];
    var selF = 0, selR = 0, selD=0;
    for (var i = 0; i < filtered.length; i++){
      var a = filtered[i];
      if(a.frozen&&a.disabledOnly){
        gD.push(a);
        if(keep.has(a.pkg))selD++;
      }else if (a.frozen){
        gF.push(a);
        if (keep.has(a.pkg)) selF++;
      } else if (a.restricted){
        gR.push(a);
        if (keep.has(a.pkg)) selR++;
      } else {
        gN.push(a);
      }
    }
    shownList = [];
    if (gF.length){
      shownList.push({_grp: 'frozen', count: gF.length, sel: selF, open: !!grpOpen.frozen});
      if (grpOpen.frozen){
        for (var j = 0; j < gF.length; j++) shownList.push(gF[j]);
      }
    }
    if(gD.length){
      shownList.push({_grp:'disabled',count:gD.length,sel:selD,open:!!grpOpen.disabled});
      if(grpOpen.disabled)shownList=shownList.concat(gD);
    }
    if (gR.length){
      shownList.push({_grp: 'restricted', count: gR.length, sel: selR, open: !!grpOpen.restricted});
      if (grpOpen.restricted){
        for (var k = 0; k < gR.length; k++) shownList.push(gR[k]);
      }
    }
    for (var n = 0; n < gN.length; n++) shownList.push(gN[n]);
  } else {
    shownList = filtered;
    applySort(shownList, sortMode);
  }

  // 重绘要保持原来的滚动位置：勾选/取消勾选也会走 render()，
  // 每次都弹回顶部的话，往下翻着选会很崩溃
  var prevTop = list.scrollTop;
  renderedCount = 0;
  list.innerHTML = '';
  appendMore();
  if (prevTop > 0){
    // 先补铺到足够高，再把滚动位置还原
    var guard = 0;
    while (renderedCount < shownList.length
           && list.scrollHeight < prevTop + list.clientHeight + 200 && guard++ < 100){
      appendMore();
    }
    list.scrollTop = prevTop;
  }
  document.getElementById('empty').style.display = (shownList.length || !adbOk) ? 'none' : 'block';
  updateInfo();
  updateActions();
  if (aotBusy) aotTick();     // 重绘后把编译进度补回去
}

/* 快滚到底部时补下一批（留 800px 提前量，避免看到空白） */
document.getElementById('list').addEventListener('scroll', function(){
  if (this.scrollTop + this.clientHeight > this.scrollHeight - 800) appendMore();
}, {passive:true});

/* 上次打开时间：首次用到时拉一次，可强制刷新 */
var idleBusy = false, idleCbs = [];
var idleMapAt = 0, IDLE_REFRESH_MS = 60 * 1000;
function ensureIdle(cb, force){
  var fresh = idleMap && (Date.now() - idleMapAt < IDLE_REFRESH_MS);
  if (idleMap && (!force || fresh)){ if (cb) cb(); return; }
  if (cb) idleCbs.push(cb);
  if (idleBusy) return;
  idleBusy = true;
  fetch('/api/usage', {method:'POST'}).then(function(r){ return r.json(); })
    .then(function(d){
      idleMap = d || {};
      idleMapAt = Date.now();
    }).catch(function(){
      idleMap = idleMap || {};
    }).then(function(){
      idleBusy = false;
      var cbs = idleCbs; idleCbs = [];
      for (var i = 0; i < cbs.length; i++){ try { cbs[i](); } catch(e){} }
    });
}

var HEALTH_KEY = {1:'hUnknown', 2:'hGood', 3:'hOverheat', 4:'hDead', 5:'hOverVolt', 6:'hFailure', 7:'hCold'};
function healthName(code){ return T(HEALTH_KEY[code] || 'hUnknown'); }

function updateBattery(b){
  var el = document.getElementById('battery');
  if (!el) return;
  lastBattery = b;
  var s = T('battery');
  if (b.health) {
    // 2 = 良好，其余（未知/过热/损坏/过压/故障/过冷）都标红
    s += (b.health === 2)
      ? ' ' + healthName(b.health)
      : ' <span style="color:#a32d2d;font-weight:600">' + healthName(b.health) + '</span>';
  }
  if (b.health_pct > 0) s += ' · ' + T('health') + b.health_pct + '%';
  if (b.temp > 0) s += ' · ' + b.temp + T('temp');
  if (b.voltage_mv > 0 && b.watts !== undefined && b.watts !== null) {
    var absW = Math.abs(Number(b.watts));
    var isChg = !!b.charging || (!!b.full && b.plugged > 0);
    var approx = b.power_factor === 2 ? '≈' : '';
    if (b.full && b.plugged > 0 && absW < 0.1) {
      s += ' · ' + T('pwrFullShort');
    } else if (isChg) {
      s += ' · ' + T('pwrChgShort') + approx + absW.toFixed(1) + 'W';
    } else {
      s += ' · ' + approx + absW.toFixed(1) + 'W';
    }
  }
  el.innerHTML = s + ' <span class="tip-i" style="color:var(--ink3)">ⓘ</span>';
}

function fmtPowerBox(p){
  if (!p || !p.supported){
    return '<div class="pwr-box"><div><div class="pwr-sub">' + T('pwrTitle') + '</div>'
         + '<div style="font-size:13px;color:var(--ink3);margin-top:2px">' + T('pwrUnsupported') + '</div></div>'
         + '<button class="edit" id="btnPwrRef" style="padding:0 12px;flex:none">' + T('pwrRefresh') + '</button></div>';
  }
  var absW = Math.abs(Number(p.watts || 0));
  var absMa = Math.abs(Math.round(Number(p.current_ma || 0)));
  var v = (Number(p.voltage_mv || 0) / 1000.0).toFixed(2);
  var isChg = !!p.charging || (!!p.full && p.plugged > 0);
  var cls = isChg ? ' chg' : ' dis';
  var headline = p.full && p.plugged > 0
    ? (absW >= 0.05 ? T('pwrFullShort') + ' · ' + absW.toFixed(2) + ' W' : T('pwrFullShort'))
    : (isChg ? T('pwrChgShort') + ' ' + absW.toFixed(2) + ' W' : T('pwrDisShort') + ' ' + absW.toFixed(2) + ' W');
  if (p.power_factor === 2 && absW > 0) headline = '≈' + headline;
  var stLabel = p.charging ? T('pwrCharging') : (p.full ? T('pwrFull') : T('pwrDischarging'));
  return '<div class="pwr-box">'
       +   '<div>'
       +     '<div class="pwr-val' + cls + '">' + headline + '</div>'
       +     '<div class="pwr-sub">' + stLabel + ' · ' + absMa + ' mA · ' + v + ' V</div>'
       +     (p.power_factor === 2 ? '<div class="pwr-sub">' + T2('cellVolts',{n:(p.voltage_mv/2000).toFixed(3)}) + '</div>'
               : p.power_mode === 2 ? '<div class="pwr-sub">' + T('cellUnchanged') + '</div>' : '')
       +   '</div>'
       +   '<button class="edit" id="btnPwrRef" style="padding:0 12px;flex:none">' + T('pwrRefresh') + '</button>'
       + '</div>';
}

function refreshLivePowerBox(){
  var slot = document.getElementById('pwrLiveSlot');
  if (!slot) return;
  fetch('/api/powernow', {method:'POST'})
    .then(function(r){ return r.json(); })
    .then(function(p){
      if (slot !== document.getElementById('pwrLiveSlot')) return;
      document.getElementById('pwrLiveSlot').innerHTML = fmtPowerBox(p);
      var rb = document.getElementById('btnPwrRef');
      if (rb) rb.onclick = refreshBatteryReading;
    })
    .catch(function(){});
}

function openPowerRank(){
  document.getElementById('modal').classList.remove('show');
  if (!adbOk){ toast(T('tAdbOff')); return; }
  document.getElementById('alertTitle').textContent = T('pwrRankTitle');
  var body = document.getElementById('alertBody');
  body.innerHTML = '<div class="panel-loading">' + T('pwrRankLoading') + '</div>';
  document.getElementById('alert').classList.add('show');
  fetch('/api/powerstats', {method:'POST'})
    .then(function(r){ return r.json(); })
    .then(function(d){
      if (!d || !d.ok){
        body.innerHTML = '<div class="panel-loading">' + escHtml((d && d.msg) || T('tUnknown')) + '</div>';
        return;
      }
      var items = d.items || [];
      if (!items.length){
        body.innerHTML = '<div class="panel-loading">' + T('pwrRankEmpty') + '</div>';
        return;
      }
      var h = '<div class="info-note" style="border-top:0;padding-top:0;margin:0 0 8px">'
            + T2('pwrRankSub', {t: d.computed_mah || 0, s: d.screen_mah || 0}) + '</div>';
      for (var i = 0; i < items.length; i++){
        var it = items[i];
        var sf = (it.safe && SF_KEY[it.safe])
          ? '<span class="tag sf sf-' + it.safe + '">' + T(SF_KEY[it.safe]) + '</span>' : '';
        var dt = it.pkg + (it.detail ? ' · ' + it.detail : '');
        h += '<div class="pwr-row" data-jump="' + escHtml(it.pkg) + '">'
           +   '<div class="pwr-l">'
           +     '<div class="pwr-nm"><span class="t">' + (i + 1) + '. ' + escHtml(it.label || it.pkg) + '</span>' + sf + '</div>'
           +     '<div class="pwr-dt">' + escHtml(dt) + '</div>'
           +   '</div>'
           +   '<div class="pwr-r">'
           +     '<div class="pwr-mah">' + it.mah + ' mAh</div>'
           +     '<div class="pwr-pct">' + it.pct + '%</div>'
           +   '</div>'
           + '</div>';
      }
      h += '<div class="info-note">' + T('pwrRankNote') + '</div>';
      body.innerHTML = h;
      var rows = body.querySelectorAll('[data-jump]');
      for (var j = 0; j < rows.length; j++){
        rows[j].onclick = function(){
          var p = this.getAttribute('data-jump');
          document.getElementById('alert').classList.remove('show');
          if (!p || p === 'android') return;
          var found = false;
          for (var k = 0; k < apps.length; k++){ if (apps[k].pkg === p){ found = true; break; } }
          if (found){
            var q = document.getElementById('q');
            if (q){ q.value = p; render(); }
          } else {
            openAppOps(p);
          }
        };
      }
    })
    .catch(function(e){
      body.innerHTML = '<div class="panel-loading">' + escHtml(String(e)) + '</div>';
    });
}

function fmtOpTime(it){
  var parts = [];
  if (it.access) parts.push(T2('opsAccess', {t: it.access}));
  if (it.dur) parts.push(T2('opsDur', {d: it.dur}));
  if (it.reject) parts.push(T2('opsReject', {t: it.reject}));
  return parts.length ? parts.join(' · ') : T('opsNever');
}

function opModeText(m){
  if (m === 'allow') return T('opsAllow');
  if (m === 'ignore' || m === 'deny' || m === 'errored') return T('opsDeny');
  if (m === 'foreground') return T('opsFg');
  return T('opsDefault');
}

function openAppOps(pkg){
  if (!adbOk){ toast(T('tAdbOff')); return; }
  var title = appLabelOf(pkg) + ' · ' + T('opsTitle');
  document.getElementById('alertTitle').textContent = title;
  var body = document.getElementById('alertBody');
  body.innerHTML = '<div class="panel-loading">' + T('opsLoading') + '</div>';
  document.getElementById('alert').classList.add('show');
  fetch('/api/appops', {method:'POST', headers:{'Content-Type':'application/json'},
        body: JSON.stringify({pkg: pkg})})
    .then(function(r){ return r.json(); })
    .then(function(d){
      if (!d || !d.ok){
        body.innerHTML = '<div class="panel-loading">' + escHtml((d && d.msg) || T('tUnknown')) + '</div>';
        return;
      }
      var ops = d.ops || [];
      var h = '<div class="sf-pkg" style="margin:2px 0 6px">' + escHtml(pkg) + '</div>';
      if(d.policy)h+=policyCard(d.policy);
      var guard=d.policy&&restrictionReason(d.policy.reason);
      if(guard)h+='<button type="button" class="choice-btn" id="guardSettings">'+policyText('系统设置','App settings')+'</button>';
      if (d.safe === 'u'){
        h += '<div class="sf-adv u">' + T('opsCritWarn') + '</div>';
      }
      h += '<div class="op-sec">' + T('opsSecBg') + '</div>';
      for (var i = 0; i < ops.length; i++){
        var it = ops[i];
        if (it.group !== 'bg') continue;
        var allowed = it.mode==='allow'||it.mode==='default';
        var label = T('op_' + it.op) || it.op;
        h += '<div class="op-row">'
           +   '<div class="op-l"><div class="op-nm">' + escHtml(label) + '</div>'
           +     '<div class="op-tm">' + escHtml(fmtOpTime(it)) + '</div></div>'
           +   '<label class="switch"><input type="checkbox" data-op="' + escHtml(it.op) + '"'
           + (allowed?' checked':'')+(guard||it.mode==='?'?' disabled':'') + '><span class="slider"></span></label>'
           + '</div>';
      }
      h += '<div class="op-sec">' + T('opsSecPriv') + '</div>';
      for (var k = 0; k < ops.length; k++){
        var pv = ops[k];
        if (pv.group !== 'priv') continue;
        var pLabel = T('op_' + pv.op) || pv.op;
        var bCls = pv.mode === 'allow' ? ' allow'
                 : (pv.mode === 'ignore' || pv.mode === 'deny') ? ' deny'
                 : pv.mode === 'foreground' ? ' fg' : '';
        h += '<div class="op-row">'
           +   '<div class="op-l"><div class="op-nm">' + escHtml(pLabel) + '</div>'
           +     '<div class="op-tm">' + escHtml(fmtOpTime(pv)) + '</div></div>'
           +   '<span class="op-badge' + bCls + '">' + escHtml(opModeText(pv.mode)) + '</span>'
           + '</div>';
      }
      h += '<div class="info-note">' + T('opsNote') + '</div>';
      body.innerHTML = h;
      var settings=body.querySelector('#guardSettings');
      if(settings)settings.onclick=function(){openPolicySettings(pkg);};
      var cbs = body.querySelectorAll('input[data-op]');
      for (var m = 0; m < cbs.length; m++){
        cbs[m].onchange = function(){
          var el = this;
          var opName = el.getAttribute('data-op');
          var wantAllow = el.checked;
          el.disabled = true;
          beginPolicy();
          fetch('/api/setop', {method:'POST', headers:{'Content-Type':'application/json'},
                body: JSON.stringify({pkg: pkg, op: opName, allow: wantAllow})})
            .then(function(r){ return r.json(); })
            .then(function(res){
              endPolicy(); el.disabled = false;setTimeout(function(){load(true,true);},350);
              if (res && res.ok){
                var actualAllow = (res.mode !== 'ignore' && res.mode !== 'deny');
                el.checked = actualAllow;
                toast(T2('opsSetOk', {op: T('op_' + opName) || opName, m: opModeText(res.mode)}), 2400);
                permsData = null;
                if (rulesTab === 'perms' && document.getElementById('rules').classList.contains('show')){
                  setTimeout(function(){ loadPermsSummary(true); }, 300);
                }
              } else {
                el.checked = !wantAllow;
                toast(restrictionReason(res&&res.reason)||policyLabel(res&&res.state),3600);
              }
            })
            .catch(function(err){
              endPolicy();load(true,true); el.disabled = false;
              el.checked = !wantAllow;
              toast(T2('opsSetFail', {m: String(err)}), 3600);
            });
        };
      }
    })
    .catch(function(e){
      body.innerHTML = '<div class="panel-loading">' + escHtml(String(e)) + '</div>';
    });
}

function cellControls(b){
  if (!HAS_BRIDGE || b.cap_mode === undefined) return '';
  function choice(id, label, mode, twice){
    return '<label>' + T(label) + '<select id="' + id + '">' +
      ['cellAuto','cellRaw',twice].map(function(k,i){
        return '<option value="' + i + '"' + (i === mode ? ' selected' : '') + '>' + T(k) + '</option>';
      }).join('') + '</select></label>';
  }
  return '<details class="cell-cal"><summary>' + T('cellTitle') + '</summary>'
    + choice('cellCap','cellCap',b.cap_mode,'cellDouble')
    + choice('cellVolt','cellVolt',b.power_mode,'cellPack')
    + '<button class="ghost" id="applyCell">' + T('cellSave') + '</button>'
    + '<div class="info-note">' + T('cellHint') + '</div></details>';
}
function saveCellModes(){
  var btn = document.getElementById('applyCell');
  if (!btn || btn.disabled) return;
  var modes = document.getElementById('cellCap').value + document.getElementById('cellVolt').value;
  btn.disabled = true;
  fetch('/api/batterycal', {method:'POST',headers:{'Content-Type':'application/json'},body:JSON.stringify({modes:modes})})
    .then(function(r){return r.json();}).then(function(d){
      if (!d || !d.ok || !d.battery) throw Error('batterycal');
      updateBattery(d.battery);
      try {
        var c = JSON.parse(localStorage.getItem(CACHE_KEY));
        if (c) { c.battery=d.battery; localStorage.setItem(CACHE_KEY,JSON.stringify(c)); }
      } catch(e){}
      if (btn === document.getElementById('applyCell') && document.getElementById('modal').classList.contains('show')) showBatteryInfo();
    }).catch(function(){btn.disabled=false;toast(T('tFail'));});
}
function refreshBatteryReading(){
  var btn=document.getElementById('btnPwrRef');
  var b=lastBattery;
  if(!btn||btn.disabled)return;
  if(!HAS_BRIDGE||!b||!b.counter_origin)return refreshLivePowerBox();
  btn.disabled=true;
  fetch('/api/batterycal',{method:'POST',body:JSON.stringify({modes:'sample'})})
    .then(function(r){return r.json();}).then(function(d){
      if(!d||!d.ok||!d.battery)throw Error('sample');
      if(btn!==document.getElementById('btnPwrRef')||!document.getElementById('modal').classList.contains('show'))return;
      var cap=document.getElementById('cellCap'),power=document.getElementById('cellVolt');
      updateBattery(d.battery);
      if(cap&&power&&(Number(cap.value)!==b.cap_mode||Number(power.value)!==b.power_mode))refreshLivePowerBox();
      else showBatteryInfo();
    }).catch(function(){btn.disabled=false;refreshLivePowerBox();});
}
function batteryExplanation(b){
  if(b.health_source==='previous')return ot('暂时读不到新数据，沿用上次校准结果，最多保留 7 天。','No new reading yet. The last result is kept for up to 7 days.');
  if(b.health_source==='delta')return ot('按三次放电读数的变化估算，样本跨度至少 30 个百分点。结果保留 7 天，仅供参考。','Estimated from three discharge readings spanning at least 30 percentage points. Kept for seven days.');
  if(b.counter_status==='delta_collecting')return ot('已采集 '+b.counter_points+' / 3 个有效读数。继续正常使用，电量再下降约 '+b.counter_gap+' 个百分点后刷新。采样期间请勿充电或重启。','Collected '+b.counter_points+' of 3 readings. Refresh after another '+b.counter_gap+' percentage points of normal discharge without charging or restarting.');
  if(b.counter_status==='delta_inconsistent')return ot('读数变化不一致，已舍弃本组样本。可在下次正常放电时重新采样。','Readings were inconsistent. Try again during the next discharge.');
  if(b.counter_status==='delta_low_start'||b.counter_status==='delta_waiting')return ot('下次电量较高时拔下充电器，在正常使用时分三次刷新，例如电量 80%、65%、50% 时。无需放空电池。','Unplug at a higher level and refresh three times during normal use, for example at 80%, 65% and 50%. No deep discharge is needed.');
  if(b.counter_status==='delta_unavailable')return ot('电量计暂未提供可用读数。可稍后刷新或查看系统电池设置。','No usable charge reading yet. Refresh later or check system battery settings.');
  if(b.health_source==='soh')return ot('百分比由系统直接报告。','Reported directly by the system.');
  if(b.health_source==='full')return ot('根据电池报告的满充容量与设计容量估算。','Estimated from full-charge and design capacities.');
  if(b.health_source==='counter')return ot('根据相隔至少 20 个电量百分点的电荷计数交叉估算。系统电量计可能存在偏差。','Estimated from charge readings at least 20 percentage points apart. Fuel gauges can vary.');
  if(b.health_pct>0)return T('battNote');
  if(b.counter_status==='learning')return ot('正在采样。电量相对起点变化至少 20 个百分点后，刷新应用列表即可复测，无需刻意充放电。','Collecting samples. Refresh the app list after a change of at least 20 percentage points. No special charging cycle is needed.');
  if(b.counter_status==='inconsistent')return ot('电荷计数与机型容量不符，无法可靠估算。请查看系统电池健康页面。','The charge counter and design capacity disagree. Check battery health in system settings.');
  if(b.counter_status==='low')return ot('电量低于 20%，请在电量回升后刷新应用列表。','Charge is below 20%. Refresh the list after charging.');
  if(b.design_src==='default')return ot('缺少可靠容量数据。可在设置中填写设计容量，满充容量仍需系统提供。','Set design capacity in Settings. A valid capacity reading is also needed.');
  return ot('系统暂未提供有效的满充容量或健康度。请查看系统电池设置。','No valid full-charge capacity or health reading is available. Check system settings.');
}
function showBatteryInfo(){
  var b = lastBattery;
  if (!b) return;
  var rows = '';
  function kv(k, v, tip){
    if (!v) return;
    rows += '<div class="info-kv"><span>' + k + '<span class="info-sub">' + tip
          + '</span></span><b>' + v + ' mAh</b></div>';
  }
  if (b.cap_factor === 2) rows += '<div class="info-note">' + T2('cellLearned',{n:Number(b.raw_last)}) + '</div>';
  else if (b.cap_mode === 2) rows += '<div class="info-note">' + T('cellUnchanged') + '</div>';
  kv('Max', b.learned_max, T('battMax'));
  kv('Last', b.learned_last, T('battLast'));
  kv('Min', b.learned_min, T('battMin'));
  if(b.health_source==='previous')rows+='<div class="info-note">'+ot('上次校准结果','Last saved result')+'</div>';
  if (b.cap_base && b.cap_base !== b.learned_last) kv(T('cellBase'),b.cap_base,T('cellSmooth'));
  if(b.health_source==='full')kv(ot('满充容量','Full charge'),b.full_mah,ot('电池报告','Fuel gauge'));
  if(b.health_source==='counter')kv(ot('推算满充容量','Est. full charge'),b.counter_mah,ot('电荷计数','Charge counter'));
  if(b.health_source==='delta')kv(ot('推算满充容量','Est. full charge'),b.counter_mah,ot('放电变化量','Discharge sample'));
  if (b.design_mah > 0){
    var srcKey = 'battDesign' + (b.design_src === 'auto' ? 'Auto'
                               : b.design_src === 'user' ? 'User'
                               : b.design_src === 'device' ? 'Device' : 'Default');
    kv(T('battDesign'), b.design_mah, T2(srcKey, {n: b.design_mah}));
  }
  var initPwr = (b.voltage_mv > 0 && b.current_ma !== undefined)
    ? {supported: true, watts: b.watts, current_ma: b.current_ma, voltage_mv: b.voltage_mv,
       power_factor:b.power_factor, power_mode:b.power_mode, charging: b.charging, full: b.full, plugged: b.plugged}
    : null;
  var title=b.health_pct>0?(b.health_source==='soh'?ot('电池健康度 ','Battery health ')+b.health_pct+'%':T2('battTitle',{p:b.health_pct+'%'})):
      (b.counter_status==='learning'||b.counter_status==='delta_collecting'?ot('电池健康度采样中','Collecting battery data'):ot('电池健康度暂不可用','Battery health unavailable'));
  askInfo(
    '<div class="info-title">' + title + '</div>'
    + '<div class="info-t">' + T('battLevel') + ' <b>' + b.level + '%</b>'
    + (b.health ? ' · ' + T('battSys') + ' <b>' + healthName(b.health) + '</b>' : '')
    + (b.temp > 0 ? ' · ' + T('temp').replace('℃','') + ' <b>' + b.temp + '°C</b>' : '') + '</div>'
    + '<div id="pwrLiveSlot">' + fmtPowerBox(initPwr) + '</div>'
    + (!b.health_pct?'<div class="info-note">'+batteryExplanation(b)+'</div>':'')
    + rows
    + (HAS_BRIDGE&&!b.health_pct?'<div class="pwr-acts"><button class="ghost" id="btnBattSystem">'+ot('系统电池设置','System battery settings')+'</button></div>':'')
    + '<div class="pwr-acts"><button class="ghost" id="btnPwrRank">' + T('pwrRankBtn') + '</button></div>'
    + (b.design_low ? '<div class="info-note" style="color:var(--red)">'
        + T2('battDesignLow', {d: b.design_mah, m: b.cap_base || b.learned_last}) + '</div>' : '')
    + cellControls(b)
    + '<div class="info-note">' + (b.health_pct?batteryExplanation(b)+'<br>':'') + T('pwrDualNote') + '</div>'
  );
  var rb = document.getElementById('btnPwrRef');
  if (rb) rb.onclick = refreshBatteryReading;
  var systemBattery = document.getElementById('btnBattSystem');
  if(systemBattery)systemBattery.onclick=openDeviceBattery;
  var applyCell = document.getElementById('applyCell');
  if (applyCell) applyCell.onclick = saveCellModes;
  var rkb = document.getElementById('btnPwrRank');
  if (rkb) rkb.onclick = openPowerRank;
  refreshLivePowerBox();
}

function updateInfo(){
  var s = T2('infoSel', {n: keep.size, t: apps.length});
  document.getElementById('info').innerHTML =
      '<span class="i-sel">' + s
    + (keep.size > 0 ? ' <span id="clearSel">' + T('clearSel') + '</span>' : '')
    + '</span><span class="i-mem" id="infoMem"></span>';
  var lst = document.getElementById('list');
  if (lst) lst.classList.toggle('multi-sel', keep.size > 0);
  document.body.classList.toggle('has-sel', keep.size > 0);
  updateMemOnly();
}

/* 只重画内存那一小段，不动「已选 N」和清除按钮 ——
   否则每 3 秒重建一次 #info，用户正在点的按钮会被换掉。 */
function updateMemOnly(){
  var el = document.getElementById('infoMem');
  if (!el) return;
  if (!memTotal){ el.innerHTML = ''; return; }
  var ug = ((memTotal - memAvail) / 1048576).toFixed(1);
  var tg = (memTotal / 1048576).toFixed(1);
  var up = ((memTotal - memAvail) * 100.0 / memTotal).toFixed(1);
  el.innerHTML = T2('infoMem', {u: ug, g: tg, p: up});
}

/* 底部按钮可用性：按「勾选了哪些应用」判断，把没意义的操作置灰。
     归档   —— 勾选非空，且都不是已归档（已归档的再归档没意义）
     建标   —— 勾选非空且全部已归档时，「归档」按钮切换为「建标」；
               仅当其中至少 1 个具备桌面图标（has_icon）时可点，无桌面图标软件不能建标
     还原   —— 勾选非空，且全部已归档
     限制   —— 勾选非空，且都不是已归档、也都不是已限制
     解限   —— 勾选非空，且都不是已归档、且全部已限制
   空选 / 断连 / 忙 一律全灰。 */
function manualPackageLimit(a){
  return !!a.restrictionGuard&&a.canLimitPackage===true;
}
function updateActions(){
  var F = document.getElementById('btnFreezeSel'),
      R = document.getElementById('btnUnfreeze'),
      S = document.getElementById('btnRestrict'),
      U = document.getElementById('btnUnrestrict');
  if (!F) return;
  var sel = apps.filter(function(a){ return keep.has(a.pkg); });
  var n = sel.length;
  var canArchive = n > 0, canRelease = n > 0, canRestrict = n > 0, canUnrestrict = n > 0;
  var protectedRows=HAS_BRIDGE?sel.filter(function(a){return !a.frozen&&!a.restricted&&!a.managed&&restrictionReason(a.restrictionGuard)&&!manualPackageLimit(a);}):[];
  var settingsOnly=protectedRows.length===1&&n===1;
  var note=document.getElementById('restrictionNote');
  note.hidden=!protectedRows.length;
  note.textContent=settingsOnly?restrictionReason(sel[0].restrictionGuard):protectedRows.length?
    policyText('限制时将跳过 '+protectedRows.length+' 个系统保护或共用身份的应用',protectedRows.length+' protected or shared apps will be skipped when restricting.'):'';
  if(note.hidden&&sel.some(function(a){return !a.frozen&&!a.restricted&&!a.managed&&(a.archiveProtected||a.safe==='u');})){
    note.hidden=false;
    note.textContent=policyText('含受保护组件，不能归档。可单独限制后台。','Protected components cannot be archived. Background limits are available.');
  }
  if(settingsOnly)S.setAttribute('data-settings',sel[0].pkg);else S.removeAttribute('data-settings');
  S.textContent=settingsOnly?policyText('系统设置','Settings'):T('restrict');
  if(!settingsOnly&&n===protectedRows.length)canRestrict=false;
  var anyHasIcon = false;
  for (var i = 0; i < n; i++){
    var a = sel[i];
    if (a.frozen||a.archiveProtected||a.safe==='u') canArchive = false;
    if (!a.frozen) canRelease = false;
    if (a.frozen && !a.disabledOnly && a.has_icon) anyHasIcon = true;
    if (a.frozen || a.restricted || (HAS_BRIDGE && a.managed)) canRestrict = false;
    if (!canUndoPolicy(a)) canUnrestrict = false;
  }
  if (canRelease){
    F.textContent = T('pinShortcut');
    F.setAttribute('data-mode', 'shortcut');
  } else {
    F.textContent = T('archive');
    F.setAttribute('data-mode', 'archive');
  }
  if (busy || !adbOk || policyWrites){
    F.disabled = R.disabled = S.disabled = U.disabled = true;
    return;
  }
  F.disabled = canRelease ? !anyHasIcon : !canArchive;
  R.disabled = !canRelease;
  S.disabled = !canRestrict;
  U.disabled = !canUnrestrict;
}

var pairAfterA11y = false;
var a11yWaitRunning = false;

function wirelessPairSupported(d){
  if (d && typeof d.wireless_supported === 'boolean') return d.wireless_supported;
  var m = navigator.userAgent.match(/Android\s+(\d+)/i);
  // 没有 Java 状态字段的 Termux 页面也按系统版本降级；未知平台按支持处理。
  return !m || parseInt(m[1], 10) >= 11;
}

function updateBanner(d){
  var el = document.getElementById('banner');
  if (!el) return;
  adbOk = d.adb_ok !== false;
  updateActions();
  if (adbOk){ el.style.display = 'none'; el.innerHTML = ''; return; }
  var a11yReady = !!d.a11y_ready;
  var a11yEnabled = !!d.a11y_enabled;
  var wirelessSupported = wirelessPairSupported(d);
  var wifiConnected = d.wifi_connected !== false;
  var bootRecReady = !!d.boot_recover_ready;
  var bootRecStatus = d.boot_recover_status || '';
  var bootRecOsBug = !!d.boot_recover_os_bug;
  var title = T('bannerFirst');
  var hint = T('bannerFirstHint');
  var primary = '';
  var primaryMode = 'pair';
  if (!wirelessSupported){
    title = T('bannerLegacy');
    hint = T('bannerLegacyHint');
    pairAfterA11y = false;
  } else if (bootRecReady && d.boot_recover_quiet && wifiConnected){
    title = policyText('本地 ADB 未连接','Local ADB offline');
    hint = policyText('仅静默重连。需要管理应用时，可在可信 WLAN 上手动恢复。','Silent retries only. Restore on trusted Wi-Fi when needed.');
    primary = T('bannerRecoverNow');
    primaryMode = 'recover';
    pairAfterA11y = false;
  } else if (bootRecReady && !wifiConnected){
    title = T('bannerRecoverTitle');
    hint = T2('bannerRecoverWifiHint', {p: adbPort});
    primary = T('bannerOpenWifi');
    primaryMode = 'wifi';
    pairAfterA11y = false;
  } else if (bootRecReady && wifiConnected){
    title = T('bannerRecoverReadyTitle');
    hint = bootRecOsBug
        ? T('bannerRecoverOsBugHint')
        : (bootRecStatus === 'untrusted_wifi'
            ? T('bannerRecoverUntrustedHint')
            : T2('bannerRecoverReadyHint', {p: adbPort}));
    primary = T('bannerRecoverNow');
    primaryMode = 'recover';
    pairAfterA11y = false;
  } else if (!wifiConnected){
    title = T('bannerWifiOff');
    hint = T('bannerWifiOffHint');
    primary = T('bannerOpenWifi');
    primaryMode = 'wifi';
    pairAfterA11y = false;
  } else {
    primary = a11yReady ? T('bannerAuto')
        : (a11yEnabled ? T('bannerA11yPending') : T('bannerA11y'));
  }
  // 「已设置的归档与限制依然生效」这句必须一直显示 ——
  // 以前 unauthorized / error 时被条件排除了，而「刚装未授权」正好是 unauthorized，
  // 用户最需要知道「不授权也不影响已经设好的东西」，却恰恰看不到这句。
  var manualAuth=HAS_BRIDGE&&d.adb_state==='unauthorized'&&!d.adb_tls;
  if(manualAuth){
    pairAfterA11y=false;
    title=policyText('本机 ADB 等待授权','Local ADB needs approval');
    hint=policyText('自动重连不会弹窗。仅在主动请求后核对系统提示，可随时取消。','Automatic retries are silent. Check the system prompt after requesting access.');
  }
  var showAppInfoBtn = wirelessSupported && wifiConnected && !a11yReady && primaryMode === 'pair';
  el.innerHTML = '<b>' + title + '</b><span class="fix">' + hint + '</span>'
    + '<span class="safe">' + T('bannerOffSafe') + '</span>'
    + '<div class="banner-actions">'
    +   (manualAuth?'<button class="banner-act primary" id="requestApproval">'+policyText('请求授权','Request approval')+'</button>':'')
    +   (wirelessSupported && primary
        ? '<button class="banner-act primary" id="bannerPrimary">' + primary + '</button>'
        : '')
    +   (showAppInfoBtn
        ? '<button class="banner-act pc" id="bannerAppInfo">' + T('bannerAppInfo') + '</button>'
        : '')
    +   '<button class="banner-act pc" id="bannerPc">' + T2('bannerPc', {p: adbPort}) + '</button>'
    + '</div>';
  el.style.display = 'flex';
  var approve=document.getElementById('requestApproval');
  if(approve)approve.onclick=function(e){
    if(!e.isTrusted||document.hidden||approve.disabled)return;
    approve.disabled=true;
    fetch('/api/requestapproval',{method:'POST'}).then(function(r){return r.json();}).then(function(d){
      if(d&&d.state==='ok'){load(true,true);return;}
      approve.disabled=false;
      toast(policyText('本次未连接。请核对授权状态，稍后手动重试。','Not connected. Check approval and retry later.'),3600);
    }).catch(function(){approve.disabled=false;toast(T('connFail'));});
  };
  var primaryBtn = document.getElementById('bannerPrimary');
  if (primaryBtn) primaryBtn.onclick = function(){
    if (primaryMode === 'wifi' || !wifiConnected){
      toast(T('bannerWifiOffToast'), 5000);
      fetch('/api/wifisettings', {method:'POST'});
      return;
    }
    if (primaryMode === 'recover'){
      triggerRecoverAdb(primaryBtn);
      return;
    }
    if (a11yReady){ startPairing(); return; }
    waitA11yThenPair(12);
  };
  var appInfoBtn = document.getElementById('bannerAppInfo');
  if (appInfoBtn) appInfoBtn.onclick = function(){
    toast(T('a11yRestrictedTip'), 7000);
    fetch('/api/appinfo', {method:'POST'});
  };
  var pcBtn = document.getElementById('bannerPc');
  if (pcBtn) pcBtn.onclick = function(){ pairAfterA11y = false; showGuide(); };
  if (pairAfterA11y && !document.hidden){
    if (a11yReady){
      pairAfterA11y = false;
      setTimeout(function(){ startPairing(); }, 500);
    } else {
      waitA11yThenPair(12);
    }
  }
}

function openA11yForPairing(){
  a11yWaitRunning = false;
  pairAfterA11y = true;
  toast(T('bannerA11yToast'), 6000);
  fetch('/api/a11ysettings', {method:'POST'});
}

function waitA11yThenPair(tries){
  if (a11yWaitRunning) return;
  a11yWaitRunning = true;
  pollA11yThenPair(tries);
}

function pollA11yThenPair(tries){
  fetch('/api/a11ystate', {method:'POST'})
    .then(function(r){ return r.json(); })
    .then(function(d){
      if (d && d.ready){
        a11yWaitRunning = false;
        pairAfterA11y = false;
        startPairing();
        return;
      }
      if (d && d.enabled && tries > 0){
        setTimeout(function(){ pollA11yThenPair(tries - 1); }, 500);
        return;
      }
      if (d && d.enabled){
        a11yWaitRunning = false;
        toast(T('bannerA11yNotReady'), 7000);
        return;
      }
      openA11yForPairing();
    })
    .catch(function(){
      a11yWaitRunning = false;
      toast(T('bannerA11yNotReady'), 7000);
    });
}

/* ---------------- 列表缓存 ----------------
   App 被杀掉再进来时（换图标也会把进程带走），1 分钟内直接用上次的快照，
   不再自动重拉一次列表；手动点刷新永远重新拉。 */
var CACHE_KEY='listCache714',CACHE_TTL=60000;
var listGeneration=0, statsBusy=false, statTimer=0, firstPaint=0, aotAt=0, uiGuard=0;
function progressLabel(text){
  var el=document.getElementById('stat');if(el&&!busy)el.textContent=text;
}
function paintSelection(li,pkg){
  var a=apps.find(function(e){return e.pkg===pkg;});
  if(!a||!li)return render();
  li.outerHTML=rowHtml(a);
  if(sortMode==='default'&&(a.restricted||a.frozen))return render();
  updateInfo();updateActions();
}
function renderStats(d,stats){
  var byName=new Map(),changed=new Set();
  d.apps.forEach(function(a){
    var delta=stats.stats[a.pkg]||{};
    var keys=['procs','wakeups','white'];
    if(stats.with_pss)keys=keys.concat(['pss','cpu_ms','power_w','active']);
    keys.forEach(function(k){
      var v=delta[k]||0;
      if((a[k]||0)!==v)changed.add(a.pkg);
      a[k]=v;
    });
    byName.set(a.pkg,a);
  });
  if(stats.battery){d.battery=stats.battery;updateBattery(d.battery);}
  d.with_pss=!!stats.with_pss;
  if(stats.mem_total){
    d.mem_total=memTotal=stats.mem_total;d.mem_pct=memPct=stats.mem_pct;d.mem_avail=memAvail=stats.mem_avail;
  }
  if(uiGuard===d.uiGuard&&(HAS_BRIDGE||typeof stats.perf==='boolean'))showPower(stats);
  hasPss=d.with_pss;
  if(sortMode!=='default'&&sortMode!=='idle'){
    render();
  }else{
    var rows=document.querySelectorAll('#list li[data-pkg]');
    for(var i=0;i<rows.length;i++){
      var key=rows[i].getAttribute('data-pkg');
      if(changed.has(key)&&byName.has(key))rows[i].outerHTML=rowHtml(byName.get(key));
    }
    updateMemOnly();
  }
}
function runStats(d,rev,epoch){
  var began=loadStartedAt,base=Date.now()-began;
  function valid(){return rev===listGeneration&&epoch===policyEpoch&&!policyWrites&&apps===d.apps;}
  statsBusy=true;
  function tick(){
    if(!valid()){if(rev===listGeneration){clearInterval(statTimer);statsBusy=false;}return;}
    progressLabel(policyText('列表就绪 · 统计中 ','List ready · ')+((Date.now()-began)/1000).toFixed(1)+'s');
  }
  clearInterval(statTimer);tick();statTimer=setInterval(tick,500);
  fetch('/api/liststats',{method:'POST',body:JSON.stringify({snapshot:d.snapshot})})
  .then(function(r){return r.json();}).then(function(s){
    if(!valid()){if(rev===listGeneration){clearInterval(statTimer);statsBusy=false;}return;}
    if(!s||!s.ok||s.snapshot!==d.snapshot||!s.stats)throw Error('stale');
    renderStats(d,s);d.sampleAt=s.sampleAt;
    clearInterval(statTimer);statsBusy=false;
    var total=Date.now()-began;
    progressLabel(s.with_pss?policyText('列表 ','List ')+(base/1000).toFixed(1)+'s · '+policyText('全部 ','All ')+(total/1000).toFixed(1)+'s':policyText('部分统计不可用','Partial data'));
    setTimeout(function(){if(valid()&&!busy)updateStat();},3500);
    setTimeout(function(){if(valid())saveCache(d);},50);
    if(!aotSynced||Date.now()-aotAt>120000){aotAt=Date.now();syncAot();}
  }).catch(function(){
    if(rev!==listGeneration)return;
    clearInterval(statTimer);statsBusy=false;
    if(valid())progressLabel(policyText('列表就绪 · 统计未完成','List ready · metrics unavailable'));
  });
}
function fillNames(d,rev,epoch){
  if(!d.pendingNames)return;
  function accept(result){
    if(rev!==listGeneration||epoch!==policyEpoch||policyWrites||apps!==d.apps||
       !result||result.snapshot!==d.snapshot||!result.names)return;
    var changed=false;
    d.apps.forEach(function(a){
      if(!Object.prototype.hasOwnProperty.call(result.names,a.pkg))return;
      var p=result.names[a.pkg];
      if(typeof p.label==='string'&&p.label){
        a.label=p.label; a.in_index=!!p.in_index; changed=true;
      }
      if(p.has_icon===true){a.has_icon=true;changed=true;}
    });
    if(changed){
      render();
      if(!busy)saveCache(d);
    }
  }
  fetch('/api/listnames',{method:'POST',body:JSON.stringify({snapshot:d.snapshot}),onNames:accept})
    .then(function(r){return r.json();}).then(accept).catch(function(){ /* retain package names */ });
}
function applyBrief(d,rev,epoch){
  checkRestoreHelp(d,rev);
  if(!d.adb_ok||!d.snapshot){applyData(d);return;}
  resetListPics();
  var prev=new Map();
  apps.forEach(function(a){prev.set(a.pkg,a);});
  d.apps.forEach(function(a){
    var old=prev.get(a.pkg);
    if(!old||old.ver!==a.ver||a.frozen!==old.frozen)return;
    ['pss','cpu_ms','power_w','active','procs','wakeups','white'].forEach(function(k){if(old[k]!=null)a[k]=old[k];});
  });
  d.uiGuard=uiGuard;
  applyData(d);
  requestAnimationFrame(function(){
    if(rev!==listGeneration||epoch!==policyEpoch||policyWrites)return;
    firstPaint=Date.now()-loadStartedAt;
    setTimeout(function(){if(rev===listGeneration&&epoch===policyEpoch&&!policyWrites)saveCache(d);},40);
  });
  runStats(d,rev,epoch);
  fillNames(d,rev,epoch);
}

/* 多选一弹窗：buttons = [{label, cb}, ...]，第一个高亮 */
function showChoice(title, body, buttons){
  document.getElementById('alertTitle').textContent = title;
  var h = '<div class="panel-loading" style="padding:6px 4px 16px;text-align:left">'
        + body.replace(/\n/g, '<br>') + '</div><div class="choice-btns">';
  for (var i = 0; i < buttons.length; i++){
    h += '<button data-ci="' + i + '" class="choice-btn'
       + (i === 0 ? ' primary' : '') + '">' + buttons[i].label + '</button>';
  }
  h += '</div>';
  var be = document.getElementById('alertBody');
  be.innerHTML = h;
  var bs = be.querySelectorAll('[data-ci]');
  for (var k = 0; k < bs.length; k++){
    bs[k].onclick = (function(idx){
      return function(){
        document.getElementById('alert').classList.remove('show');
        if (buttons[idx].cb) buttons[idx].cb();
      };
    })(k);
  }
  document.getElementById('alert').classList.add('show');
}

/* 通用说明面板 */
function showAlert(title, body){
  document.getElementById('alertTitle').textContent = title;
  document.getElementById('alertBody').innerHTML = '<div class="panel-loading" style="padding:8px 4px 0">'
    + body.replace(/\n/g, '<br>') + '</div>';
  document.getElementById('alert').classList.add('show');
}

function applyData(d){
  if(!d.cached)updateBanner(d);
  var failed = !d || d.adb_ok === false;
  if (failed){
    // 断线/错误载荷不代表“没有应用”：保留上次有效列表与归档/限制计数，
    // 只显示连接提示，避免一次瞬时失败把已经加载好的列表清空。
    if (!apps.length && d && d.apps) apps = d.apps;
    apps.forEach(function(a){a.unverified=true;});
    updateStat();
    render();
    return;
  }
  if(!HAS_BRIDGE&&typeof d.perf==='boolean')showPower(d);
  apps = d.apps || [];
  // 历史面板可能比列表先打开（冷启动直接点开），那时 apps 还是空的，
  // 名字只能回落到包名。列表一到就补渲染一次，避免「历史里全是包名」的错觉。
  var his = document.getElementById('history');
  if (his && his.classList.contains('show')){ renderHistory(hisCache); updateBkCount(); }
  idxReady = !!(apps.length && apps[0].idx_ready && d.idx_at>0);
  idxPartial = !!(d && d.idx_partial);
  adbPort = (d && d.adb_tcp_port) || 5555;
  idxAt = idxReady ? d.idx_at : 0;
  try { localStorage.setItem('idxAt', String(idxAt)); } catch (e) {}
  updateIdxAt();
  updateIdxHint();
  // 索引刚跑完 → 自动回到设置页，让用户直接看到「上次完成：刚刚」。
  // 🔴 不能只靠 Java 注入 __idxDone：索引要跑 1 分钟，这期间 App 常被系统
  //    回收，WebView 重建后 window.__idxDone 根本不存在，注入静默失败，
  //    结果就是「只回到了 App，停在列表页」。这里按「服务器端 idx_at」
  //    判断，页面重载也能补上（idxAck 记住已提示过的那个时间点）。
  if (!d.cached && !idxPartial && idxAt > 0 && Date.now() - idxAt < 5 * 60 * 1000){
    var ack = 0;
    try { ack = parseInt(localStorage.getItem('idxAck') || '0', 10) || 0; } catch (e) {}
    if (ack !== idxAt){
      try { localStorage.setItem('idxAck', String(idxAt)); } catch (e) {}
      openSettings();
    }
  }
  // AOT 状态同步已挪到 load()：手动刷新也要重新对一次设备状态
  // 系统反复取消性能模式 → 后台已暂停维持，这里说明一次（同一个时间点只弹一次）
  if (d.perf_paused){
    var sig = 'perfPausedShown:' + (d.perf_reverts || '');
    if (localStorage.getItem(sig) !== '1'){
      localStorage.setItem(sig, '1');
      var parts = (d.perf_reverts || '').split(',').filter(function(x){ return x; });
      var now = Date.now(), ago = [];
      for (var i = parts.length - 1; i >= 0; i--){
        var s2 = Math.round((now - parseInt(parts[i], 10)) / 1000);
        ago.push(s2 < 60 ? s2 + T('secAgo') : Math.round(s2 / 60) + T('minAgo'));
      }
      showAlert(T('perfPausedTitle'),
                T2('perfPausedBody', {n: parts.length, when: ago.join('、')}));
    }
  }
  if (d.with_pss) {
    hasPss = true;
    memTotal = d.mem_total || 0;
    memPct = d.mem_pct || 0;
    memAvail = d.mem_avail || 0;
  }
  if (d.battery) updateBattery(d.battery);
  // 第一次拿到数据说明 ADB 通了，这时才做保活初始化（加白名单要执行 shell）
  if (!d.cached&&!keepInited){keepInited=true;keepAliveInit();}
  // 右上角固定显示归档/限制数量（内存总量已在底部汇总里）
  lastFrozen = d.frozen || 0;
  lastRestricted = d.restricted_count || 0;
  updateStat();
  render();
  // /api/usage 会执行数秒的 dumpsys；只有「闲置」排序需要它，普通刷新不再强制重查。
  // 切到闲置排序时由排序按钮按需触发，60 秒内的新数据直接复用。
  if (sortMode === 'idle') ensureIdle(render, true);
}

function saveCache(d){
  if (policyWrites || !d || d.adb_ok === false || !Array.isArray(d.apps)) return;
  try {
    localStorage.setItem(CACHE_KEY, JSON.stringify({
      t:Date.now(),archiveStates:1,sampleAt:d.sampleAt||0,apps:d.apps||[],with_pss:!!d.with_pss,
      mem_total: d.mem_total, mem_pct: d.mem_pct, mem_avail: d.mem_avail,
      battery: d.battery || null, frozen: d.apps===apps?lastFrozen:d.frozen||0,
      restricted_count: d.restricted_count || 0, perf: d.perf,
      // 🔴 索引状态必须一起缓存：漏了这两个字段，走缓存渲染时
      //    「上次完成」和索引引导条都会消失（实测「打断索引后看不到引导条」）
      idx_at: d.idx_at || 0, idx_partial: !!d.idx_partial
    }));
  } catch (e) { /* 配额超了就算了，不影响主流程 */ }
}

/* 返回 0=没有缓存 / 1=缓存新鲜（可直接用，不必再拉）/ 2=缓存已过期（先画出来再后台刷新）
   allowStale=true 时即使过期也会先渲染 —— 冷启动等授权的那几秒不应该是一片空白 */
function restoreCache(allowStale){
  try {
    var raw = localStorage.getItem(CACHE_KEY);
    if (!raw) return 0;
    var d = JSON.parse(raw);
    if (!d || !d.t) return 0;
    var fresh = (Date.now() - d.t) <= CACHE_TTL;
    if (!fresh && !allowStale) return 0;
    if(!Array.isArray(d.apps)||!d.archiveStates)return 0;
    if(!fresh||!d.sampleAt||Date.now()-d.sampleAt>CACHE_TTL){
      d.apps.forEach(function(a){a.procs=a.pss=a.cpu_ms=a.power_w=a.wakeups=0;a.active=false;});
      d.with_pss=false;
    }
    d.cached=true;
    if(HAS_BRIDGE)d.apps.forEach(function(a){a.unverified=true;});
    if(HAS_BRIDGE)adbOk=false;
    applyData(d);
    return fresh ? 1 : 2;
  } catch (e) { return 0; }
}

/* 刷新图标的旋转：用 rAF 自己累加角度，停下来时一定停在整圈上。
   用 CSS animation 的话，remove 那一刻会停在任意角度，看起来像卡了一下。 */
var spinDeg = 0, spinOn = false, spinStop = false, spinLimit = -1, spinLast = 0, spinEl = null;
function spinFrame(ts){
  if (!spinOn) return;
  if (!spinEl) spinEl = document.getElementById('btnRefresh');
  if (!spinLast) spinLast = ts;
  var dt = Math.min(ts - spinLast, 64);   // 掉帧时别一下跳太远
  spinLast = ts;
  var step = dt * 360 / 780;              // 780ms 一圈
  if (spinStop && spinLimit < 0) spinLimit = Math.ceil(spinDeg / 360) * 360;
  spinDeg += step;
  if (spinLimit >= 0 && spinDeg >= spinLimit){
    spinDeg = spinLimit;
    spinOn = false;
    if (spinEl){ spinEl.style.transform = ''; spinEl.classList.remove('spinning'); }
    return;
  }
  if (spinEl) spinEl.style.transform = 'rotate(' + spinDeg + 'deg)';
  requestAnimationFrame(spinFrame);
}
function spinStart(){
  if (spinOn) return;
  spinOn = true; spinStop = false; spinLimit = -1; spinLast = 0;
  spinEl = document.getElementById('btnRefresh');
  if (spinEl) spinEl.classList.add('spinning');
  requestAnimationFrame(spinFrame);
}
function spinFinish(){ if (spinOn) spinStop = true; }

/* WebView 可见和 Activity 恢复常相隔 500ms。配对中由终态负责刷新。 */
var lastLoadAt = 0;
var changedPackages=false;
window.__packagesChanged=function(rows){
  // The native list and row reads share a serial queue. An earlier row patch
  // will be superseded by the full read, never schedule a second full read.
  if(Array.isArray(rows)&&loadBusy&&!adbOk)return;
  if(Array.isArray(rows)&&adbOk&&!policyWrites&&!busy&&!document.hidden){
    var map=new Map(),dirty=false;
    rows.forEach(function(row){map.set(row.pkg,row);});
    apps.forEach(function(a){
      var r=map.get(a.pkg);
      if(!r)return;
      if(a.frozen===r.frozen&&!!a.suspended===!!r.suspended&&!!a.awake===!!r.awake&&
          (a.disabledOnly||0)===(r.disabledOnly||0))return;
      a.frozen=r.frozen;a.suspended=!!r.suspended;a.awake=!!r.awake;a.disabledOnly=r.disabledOnly||0;
      a.launcher=!r.frozen&&a.has_icon;
      dirty=true;
    });
    if(dirty){
      lastFrozen=apps.filter(function(a){return a.frozen&&!a.disabledOnly;}).length;
      render();updateStat();
      if(document.getElementById('history').classList.contains('show'))updateBkCount();
      try{localStorage.removeItem(CACHE_KEY);}catch(e){}
    }
    return;
  }
  changedPackages=true;
  if(!document.hidden&&!pairStarting&&!chanSwitch&&!policyWrites&&!busy)load(true,true);
};
window.__onHostResume=function(){
  if(!document.hidden&&restoreReturn){
    restoreReturn=false;restoreCheck=listGeneration+1;load(true,true);return;
  }
  if (document.hidden || pairStarting || chanSwitch) return;
  if (bootPoll){bootQuery('state');return;}
  if(changedPackages&&!policyWrites&&!busy){load(true,true);return;}
  if (loadBusy || policyWrites || Date.now()-lastLoadAt<1200)return;
  // 通道不可用（横幅亮着）时不走 15 秒节流：用户很可能刚去 Shizuku App 或
  // 系统弹窗里点了允许，切回来必须立刻核对一次，否则要等 15 秒或手动刷新。
  // 这是用户主动切回触发的，不是常驻轮询，没有额外功耗。
  if (!adbOk){ load(true); return; }
  if (statsBusy || Date.now() - lastLoadAt < 15000) return;
  load(true);
};
document.addEventListener('visibilitychange',window.__onHostResume);

var loadRetry = 0;
var loadBusy = false, loadQueued = false, loadStartedAt = 0;
var loadRetryTimer = null;

function finishLoad(){
  flushPendingLoc();
  loadBusy = false;
  if (loadQueued){
    loadQueued = false;
    load(true);
    return;   // 保持转圈不中断，下一轮 load() 会接续同一动画
  }
  if(wifiConnecting){wifiConnecting=false;paintChanRow();}
  var btn = document.getElementById('btnRefresh');
  if (btn) btn.disabled = false;
  spinFinish();
  refreshing = false;
}

function load(force, mustRefresh){
  if (loadBusy){
    // 同时到达的 onResume / visibilitychange 属于同一轮自动刷新：
    // 直接合并；但刚执行完限制/归档等写操作（mustRefresh=true）绝不能被吞掉。
    if (mustRefresh || (force && !HAS_BRIDGE)){
      loadQueued = true;
    }
    return;
  }
  if (loadRetryTimer){
    clearTimeout(loadRetryTimer);
    loadRetryTimer = null;
  }
  var rev=++listGeneration;
  changedPackages=false;
  clearInterval(statTimer);statsBusy=false;loadBusy=true;
  loadStartedAt = Date.now();
  lastLoadAt = loadStartedAt;
  // force=true 表示手动刷新或刚做过操作，必须拿新数据
  var state = force ? 0 : restoreCache(true);
  // 1 分钟内的缓存直接用它，不必再拉；过期的缓存也已经画出来了，继续后台刷新
  if (state === 1 && !HAS_BRIDGE){ loadBusy = false; return; }

  refreshing = true;
  var btn = document.getElementById('btnRefresh');
  if (btn) btn.disabled = true;
  spinStart();

  // 已经有内容（旧缓存）时不要用「读取列表中」把摘要行顶掉，转圈本身就是提示
  var el = document.getElementById('stat');
  if (el) el.textContent=state?policyText('缓存 · 正在核验','Cached · checking'):T('loadingList');

  var requestedAt=policyEpoch;
  fetch(HAS_BRIDGE?'/api/list?phase=base':'/api/list?pss=1').then(function(r){ return r.json(); }).then(function(d){
    if(policyWrites||requestedAt!==policyEpoch){finishLoad();return;}
    if(!d||!Array.isArray(d.apps)||d.bridgeError||(HAS_BRIDGE&&typeof d.adb_ok!=='boolean'))throw Error('list');
    // The list request actually opens the transport. Discard the pre-connect snapshot.
    if(HAS_BRIDGE && document.getElementById('settings').classList.contains('show')){
      wifiConnecting=false;
      renderChan();
    }
    var wasOk = adbOk;
    if(HAS_BRIDGE)applyBrief(d,rev,requestedAt);else{saveCache(d);applyData(d);}
    // 手动刷新（force）、首次连通或刚从「未连接」恢复时，同步一次设备真实 AOT 状态；
    // 未连接（adb_ok === false）时绝不提前置 aotSynced=true，避免配对成功后漏同步。
    if (d && d.adb_ok !== false){
      if (!wasOk) aotSynced = false;
      if (!HAS_BRIDGE&&(force||!aotSynced))syncAot();
    }
    // Shizuku 通道下，冷启动时 binder 可能晚到几百毫秒 → 首屏会被判成「未连接」。
    // 这里自动重试两次，避免用户看到一片空白还要手动刷新。
    if (d && d.adb_ok === false && d.adb_state!=='unauthorized' && loadRetry < 2){
      loadRetry++;
      loadRetryTimer = setTimeout(function(){
        loadRetryTimer = null;
        load(true);
      }, 1800);
    } else if (d && d.adb_ok !== false){
      loadRetry = 0;
    }
    finishLoad();
  }).catch(function(e){
    if (state === 0 && el) el.textContent = T('connFail');
    toast(T2('tConnFail', {m: e}));
    finishLoad();
  });
}

var _chkDragSuppressClick = 0;
document.getElementById('list').addEventListener('click', function(e){
    var pol=e.target.closest('[data-policy]');if(pol){policyDetails(pol.getAttribute('data-policy'));return;}
  if (Date.now() - _chkDragSuppressClick < 320) return;
  if (e.target.closest('.aot-sw')) return;   // AOT 开关走单独的处理
  if (e.target.closest('.kill-x')) return;   // 清理按钮也走单独的处理
  if (e.target.closest('.loc-btn')) return;       // 定位按钮：只定位，不勾选这个应用
  if (e.target.closest('.share-apk-btn')) return; // 分享 APK 按钮：只提取分享，不取消勾选
  if (e.target.closest('.proc-btn')) return; // 展开进程明细：不勾选
  if (e.target.closest('.proc-wrap')) return;// 进程面板内部的点击不勾选
  var gh = e.target.closest('.grp-hdr');
  if (gh){
    var g = gh.getAttribute('data-grp');
    if (g === 'frozen' || g === 'restricted' || g==='disabled'){
      grpOpen[g] = !grpOpen[g];
      try { localStorage.setItem('grpOpen_' + g, grpOpen[g] ? '1' : '0'); } catch (ex) {}
      render();
    }
    return;
  }
  var sf = e.target.closest('.tag.sf');
  if (sf){ openSafetyInfo(sf.getAttribute('data-safe'), true); return; } // 安全徽标：看详情（含 MineApp 独家），不勾选
  var li = e.target.closest('li');
  if (!li || busy) return;
  var pkg = li.getAttribute('data-pkg');
  if (!pkg) return;
  if (keep.has(pkg)) keep.delete(pkg); else keep.add(pkg);
  saveKeep();paintSelection(li,pkg);
});

/* 复选框列滑动多选：
   - 仅当已勾选 >= 1 个应用，且手指落点在左侧复选框列（.chk 区域）时启用；
   - 其余区域（应用名/包名/AOT/右侧）绝不触发滑动多选，保持正常滚动与侧滑。 */
var _chkDrag = {
  armed: false, active: false, startX: 0, startY: 0, lastY: 0,
  startPkg: '', startWasOn: false, mode: null, lastIdx: -1, raf: 0
};
(function(){
  var lst = document.getElementById('list');
  if (!lst) return;
  function inChkColumn(li, x, target){
    if (target && target.closest && target.closest('.chk')) return true;
    var chk = li.querySelector('.chk');
    if (!chk) return false;
    var r = chk.getBoundingClientRect();
    return x >= r.left - 18 && x <= r.right + 10;
  }
  function pkgIndex(pkg){
    for (var i = 0; i < shownList.length; i++){
      if (shownList[i] && shownList[i].pkg === pkg) return i;
    }
    return -1;
  }
  function applyRowSelected(pkg, on){
    if (!pkg) return;
    if (on) keep.add(pkg); else keep.delete(pkg);
    var li = lst.querySelector('li[data-pkg="' + pkg.replace(/"/g, '\\"') + '"]');
    if (li){
      li.classList.toggle('on', on);
      li.classList.add('drag-hit');
      var c = li.querySelector('.chk');
      if (c) c.textContent = on ? '✓' : '';
      syncRowActionBtn(li, pkg, on);
    }
  }
  function liAtY(y){
    var lr = lst.getBoundingClientRect();
    var probeX = lr.left + 32;
    var cy = Math.max(lr.top + 4, Math.min(lr.bottom - 4, y));
    var el = document.elementFromPoint(probeX, cy);
    return el && el.closest ? el.closest('#list > li[data-pkg]') : null;
  }
  function sweepToY(y){
    var li = liAtY(y);
    if (!li) return;
    var pkg = li.getAttribute('data-pkg');
    var idx = pkgIndex(pkg);
    if (idx < 0) return;
    if (_chkDrag.mode === null){
      // 起点未选 → 勾选模式；起点已选时，看滑进的下一行：未选则连选扩展，已选则连取消
      if (!_chkDrag.startWasOn){
        _chkDrag.mode = true;
      } else if (pkg !== _chkDrag.startPkg){
        _chkDrag.mode = !keep.has(pkg);
      } else {
        return;
      }
      applyRowSelected(_chkDrag.startPkg, _chkDrag.mode);
    }
    var from = _chkDrag.lastIdx >= 0 ? _chkDrag.lastIdx : idx;
    var lo = Math.min(from, idx), hi = Math.max(from, idx);
    for (var i = lo; i <= hi; i++){
      if (shownList[i] && shownList[i].pkg) applyRowSelected(shownList[i].pkg, _chkDrag.mode);
    }
    _chkDrag.lastIdx = idx;
    saveKeep(); updateInfo(); updateActions();
  }
  function stopAutoScroll(){
    if (_chkDrag.raf){ cancelAnimationFrame(_chkDrag.raf); _chkDrag.raf = 0; }
  }
  function tickAutoScroll(){
    if (!_chkDrag.active){ _chkDrag.raf = 0; return; }
    var lr = lst.getBoundingClientRect();
    var edge = 56, speed = 0;
    if (_chkDrag.lastY < lr.top + edge){
      speed = -Math.ceil((lr.top + edge - _chkDrag.lastY) / 5);
    } else if (_chkDrag.lastY > lr.bottom - edge){
      speed = Math.ceil((_chkDrag.lastY - (lr.bottom - edge)) / 5);
    }
    if (speed !== 0){
      lst.scrollTop += speed;
      if (lst.scrollTop + lst.clientHeight > lst.scrollHeight - 800) appendMore();
      sweepToY(_chkDrag.lastY);
      _chkDrag.raf = requestAnimationFrame(tickAutoScroll);
    } else {
      _chkDrag.raf = 0;
    }
  }
  function endDrag(){
    stopAutoScroll();
    var wasActive = _chkDrag.active;
    _chkDrag.armed = false;
    _chkDrag.active = false;
    _chkDrag.mode = null;
    _chkDrag.lastIdx = -1;
    lst.classList.remove('drag-sel');
    var hits = lst.querySelectorAll('li.drag-hit');
    for (var i = 0; i < hits.length; i++) hits[i].classList.remove('drag-hit');
    if (wasActive){
      _chkDragSuppressClick = Date.now();
      saveKeep(); updateInfo(); updateActions();
    }
  }
  lst.addEventListener('touchstart', function(e){
    if (e.touches.length !== 1 || busy || keep.size === 0) return;
    if (document.querySelector('.sheet.show, .modal.show, .risk.show')) return;
    var li = e.target && e.target.closest ? e.target.closest('#list > li[data-pkg]') : null;
    if (!li) return;
    var t = e.touches[0];
    if (!inChkColumn(li, t.clientX, e.target)) return;
    var pkg = li.getAttribute('data-pkg');
    _chkDrag.armed = true;
    _chkDrag.active = false;
    _chkDrag.startX = t.clientX;
    _chkDrag.startY = t.clientY;
    _chkDrag.lastY = t.clientY;
    _chkDrag.startPkg = pkg;
    _chkDrag.startWasOn = keep.has(pkg);
    _chkDrag.mode = _chkDrag.startWasOn ? null : true;
    _chkDrag.lastIdx = pkgIndex(pkg);
  }, {passive:true});
  lst.addEventListener('touchmove', function(e){
    if (!_chkDrag.armed && !_chkDrag.active) return;
    if (e.touches.length !== 1){ endDrag(); return; }
    var t = e.touches[0];
    var dx = t.clientX - _chkDrag.startX;
    var dy = t.clientY - _chkDrag.startY;
    if (!_chkDrag.active){
      // 水平滑动优先放行给侧滑进入设置
      if (Math.abs(dx) > 12 && Math.abs(dx) > Math.abs(dy) * 1.2){
        _chkDrag.armed = false;
        return;
      }
      if (Math.abs(dy) < 8) return;
      _chkDrag.active = true;
      _tsw = false;
      lst.classList.add('drag-sel');
      if (_chkDrag.mode !== null) applyRowSelected(_chkDrag.startPkg, _chkDrag.mode);
    }
    if (e.cancelable) e.preventDefault();
    _chkDrag.lastY = t.clientY;
    sweepToY(t.clientY);
    if (!_chkDrag.raf) _chkDrag.raf = requestAnimationFrame(tickAutoScroll);
  }, {passive:false});
  lst.addEventListener('touchend', endDrag, {passive:true});
  lst.addEventListener('touchcancel', endDrag, {passive:true});
})();

/* 进程明细：展开 / 收起。面板里的 × 已移除 —— 无 root 时杀不了单个子进程，
   留着会让人以为「只关这一个」，实际是应用级的。 */
document.getElementById('list').addEventListener('click', function(e){
  var ob = e.target.closest('.ops-btn');
  if (ob){ openAppOps(ob.getAttribute('data-opsbtn')); return; }
  var b = e.target.closest('.proc-btn');
  if (!b) return;
  toggleProcs(b.getAttribute('data-procbtn'), b);
});

/* 单应用清理：am kill 只杀后台进程，不动自启动，也不改启用状态 */
document.getElementById('list').addEventListener('click', function(e){
  var kx = e.target.closest('.kill-x');
  if (!kx) return;
  if (!adbOk){ toast(T('tAdbOff')); return; }
  var pkg = kx.getAttribute('data-kill');
  // 两段式反馈：
  //   ① 立刻把「N 进程 ›」标注摘掉（后台已经 force-stop，不必等列表刷新）
  //   ② 0.8 秒后整行滑出列表 —— 留这一下让用户看清是哪一行被处理了
  // 下次刷新时后端如实返回（该应用没进程了就不会再带 procs 字段）。
  var li = kx.closest('li');
  if (li){
    var pb = li.querySelector('[data-procbtn]');
    if (pb){
      var sp = pb.previousElementSibling;
      if (sp && sp.className === 'sep') sp.parentNode.removeChild(sp);
      pb.parentNode.removeChild(pb);
    }
    // 展开着的进程面板一起收起：进程都没了，还挂着一堆明细没意义
    var nx = li.nextElementSibling;
    if (nx && nx.classList.contains('proc-wrap')) nx.parentNode.removeChild(nx);
  }
  for (var i = 0; i < apps.length; i++){
    if (apps[i].pkg === pkg){ apps[i].procs = 0; break; }
  }
  setTimeout(function(){
    if (li && li.parentNode) li.parentNode.removeChild(li);
    for (var j = 0; j < apps.length; j++){
      if (apps[j].pkg === pkg){ apps.splice(j, 1); break; }
    }
  }, 800);
  fetch('/api/kill', {method:'POST', headers:{'Content-Type':'application/json'},
        body: JSON.stringify({pkg: pkg, pss: -1})}).catch(function(){});
});

/* AOT 预编译：点开关 → 轨道变成进度条（秒数同步显示在标签上），完成后就地刷新 */
var aotBusy = false;
/* 编译进度必须是全局状态：列表刷新会重绘整行，闭包里抓着的旧节点一旦脱离文档，
   进度条就"消失"了，而 aotBusy 还是 true —— 再点只会提示「编译中」。
   现在每帧都按 data-pkg 重新找节点，重绘多少次都不丢。 */
var aotPkg = null, aotT0 = 0, aotWantOn = false, aotTimer = null;
/* 已经确认过「就算超时也要再试一次」的包，避免确认框点确定后又弹一次 */
var aotForcePkg = null;

/* 画一帧编译进度；节点可能被 render() 换掉，所以每次重新查 */
function aotTick(){
  if (!aotBusy || !aotPkg) return;
  var el = document.querySelector('#list .aot-sw[data-pkg="' + aotPkg + '"]');
  if (!el) return;                       // 被搜索/排序筛出视图了
  el.classList.remove('on');
  el.classList.add('busy');
  var fill = el.querySelector('.fill'), pctEl = el.querySelector('.pct');
  var t = (Date.now() - aotT0) / 1000;
  var pct = Math.min(99, 99 * (1 - Math.pow(0.5, (t + 3) / 20)));
  if (fill) fill.style.width = pct.toFixed(1) + '%';
  if (pctEl){
    var sec = Math.floor(t);
    pctEl.textContent = sec < 60 ? (sec + 's')
                      : (Math.floor(sec / 60) + ':' + ('0' + (sec % 60)).slice(-2));
  }
}
document.getElementById('list').addEventListener('click', function(e){
  var sw = e.target.closest('.aot-sw');
  if (!sw) return;
  if (aotBusy){ toast(T('tCompiling')); return; }
  if (!adbOk){ toast(T('tAdbOff')); return; }
  var pkg = sw.getAttribute('data-pkg');
  var wantOn = sw.getAttribute('data-aot') !== '1';

  var cur = null;
  for (var ic = 0; ic < apps.length; ic++) if (apps[ic].pkg === pkg) { cur = apps[ic]; break; }

  // 上次这个应用全量编译超时过：先提醒，别让人白等 10 分钟又失败
  if (wantOn && cur && aotTimeout.has(aotKey(cur)) && aotForcePkg !== pkg){
    askConfirm(T2('cfmAotTimeout', {n: cur.label}), function(){
      aotForcePkg = pkg;
      // 重新取一次节点：确认框弹出期间列表可能已重绘，旧节点已经脱离文档
      setTimeout(function(){
        var el = document.querySelector('#list .aot-sw[data-pkg="' + pkg + '"]');
        if (el) el.click();
        aotForcePkg = null;
      }, 60);
    });
    return;
  }

  aotBusy = true;
  aotPkg = pkg;
  aotWantOn = wantOn;
  var t0 = Date.now();
  aotT0 = t0;
  // 真实耗时不可知（微信 speed 编译要 6 分钟+），用渐近曲线：起步快、后段缓慢逼近 99%，
  // 左侧标签显示真实已用时
  aotTick();
  if (aotTimer) clearInterval(aotTimer);
  aotTimer = setInterval(aotTick, 200);
  function settle(ok){
    if (aotTimer){ clearInterval(aotTimer); aotTimer = null; }
    var el = document.querySelector('#list .aot-sw[data-pkg="' + pkg + '"]');
    if (el){
      el.classList.remove('busy');
      var f = el.querySelector('.fill'); if (f) f.style.width = '0%';
      var pe = el.querySelector('.pct'); if (pe) pe.textContent = '';
      el.classList.toggle('on', !!ok && wantOn);
      if (ok) el.setAttribute('data-aot', wantOn ? '1' : '0');
    }
    aotBusy = false;
    aotPkg = null;
  }

  fetch('/api/aot', {method:'POST', headers:{'Content-Type':'application/json'},
                     body: JSON.stringify({pkg: pkg, on: wantOn})})
    .then(function(r){ return r.json(); })
    .then(function(d){
      if (!d.ok){
        settle(false);
        // 撞了 570 秒上限：记下来，下次点之前先提醒
        if (d.timeout && cur){ aotTimeout.add(aotKey(cur)); saveAotTimeout(); }
        // busy = 后台已经有一个编译在跑（Java 侧的单飞保护），不是失败
        if (d.busy) toast(T('tCompiling'));
        else if (d.lowmem) toast(T2('tLowMem', {n: d.avail_mb}));
        else toast(T2('tFail', {m: d.msg || T('tUnknown')}));
        return;
      }
      settle(true);
      var one = null;
      for (var i2 = 0; i2 < apps.length; i2++) if (apps[i2].pkg === pkg) { one = apps[i2]; break; }
      if (wantOn) aotDone.add(aotKey(one || {pkg: pkg})); else aotDone.delete(aotKey(one || {pkg: pkg}));
      saveAot();
      if (wantOn && one){ aotTimeout.delete(aotKey(one)); saveAotTimeout(); }   // 这次成了，清掉超时记录
      var secs = Math.round((Date.now() - t0) / 1000);
      if (d.skipped) toast(wantOn ? T('tAlready') : T('tNotAot'));
      else toast(wantOn ? T2('tCompiled', {n: secs}) : T2('tReverted', {n: secs}));
    })
    .catch(function(){ settle(false); });
});

/* 桌面定位：首次 dump 找坐标（约 2.3 秒），之后 2 分钟内走缓存；
   15 秒内重复点同一个应用 = 用户觉得位置不对，强制重查。 */
var locCache = {};
try { locCache = JSON.parse(localStorage.getItem('locCache') || '{}') || {}; } catch (e) { locCache = {}; }
var locLastPkg = '', locLastAt = 0;
var idxReady = false;
/* 索引没建完（上次遍历中途被打断）：部分应用没有定位按钮，要提示去补齐 */
var idxPartial = false;
/* adbd 的 TCP 端口。默认 5555；只有用户在引导弹窗里主动改过才会变，
   旧用户完全感知不到这个功能的存在 */
var adbPort = 5555;
var idxAt = 0, idxNotified = 0;
var LOC_TTL = 2 * 60 * 1000;
var LOC_FORCE = 15000;
/* 索引多久算过期。桌面经常变（装应用、拖图标、开关文件夹），
   超过这个时长就提示重建 —— 否则会一直用失效索引，定位慢得像没反应。 */
var IDX_STALE_MS = 24 * 3600 * 1000;

var shareApkBusy = false;
document.getElementById('list').addEventListener('click', function(e){
  var sbtn = e.target.closest('[data-share-apk]');
  if (!sbtn) return;
  if (shareApkBusy) return;
  var pkg = sbtn.getAttribute('data-share-apk');
  if (!pkg) return;
  shareApkBusy = true;
  sbtn.classList.add('busy');
  toast(T('apkShareBusy'), 1600);
  fetch('/api/shareapk', {
    method:'POST',
    headers:{'Content-Type':'application/json'},
    body: JSON.stringify({pkg: pkg, lang: lang() === 'en' ? 'en' : 'zh'})
  }).then(function(r){ return r.json(); })
    .then(function(d){
      shareApkBusy = false;
      sbtn.classList.remove('busy');
      if (d && d.ok){
        var sz = formatApkSize(d.bytes);
        toast(d.split
            ? T2('apkShareSplitOk', {c: d.splitCount || 2, n: d.name || '', s: sz})
            : T2('apkShareOk', {n: d.name || '', s: sz}));
      } else {
        var ec = d && d.err;
        toast(T(ec === 'not_found' ? 'apkShareNotFound'
            : (ec === 'unreadable' ? 'apkShareUnreadable' : 'apkShareFail')));
      }
    })
    .catch(function(){
      shareApkBusy = false;
      sbtn.classList.remove('busy');
      toast(T('apkShareFail'));
    });
});

document.getElementById('list').addEventListener('click', function(e){
  var btn = e.target.closest('[data-loc]');
  if (!btn) return;
  var pkg = btn.getAttribute('data-loc');
  var one = null;
  for (var i = 0; i < apps.length; i++) if (apps[i].pkg === pkg) { one = apps[i]; break; }
  var label = one ? one.label : '';
  var now = Date.now();
  var force = (locLastPkg === pkg && now - locLastAt < LOC_FORCE);
  var c = locCache[pkg];
  locLastPkg = pkg; locLastAt = now;

  // 🔴 刷新中列表正在重建，这会儿点定位大概率落空（实测「点了没反应」）。
  //    记下意图，刷新一结束立刻执行，同时告诉用户已经收到点击。
  if (refreshing){
    pendingLoc = {pkg: pkg, label: label, force: force, c: c, now: now};
    toast(T('locWaitRefresh'));
    return;
  }

  // 没索引、或索引已过期：问一次要不要初始化。
  //
  // 🔴 以前用 localStorage['locIdxAsked'] === '1' 做永久标记，结果是
  //    用户第一次点了「直接查找」之后**永远不会再被提示**，索引一直没建，
  //    每次定位都退化成遍历整个桌面（实测 47 秒），看起来就像「点了没反应」。
  //    改成记时间戳：24 小时内不重复打扰，过期后重新提示。
  var askedAt = parseInt(localStorage.getItem('locIdxAskedAt') || '0', 10) || 0;
  var askedRecently = askedAt > 0 && (Date.now() - askedAt < IDX_STALE_MS);
  var idxStale = idxAt > 0 && (Date.now() - idxAt > IDX_STALE_MS);
  if ((!idxReady || idxStale) && !askedRecently){
    localStorage.setItem('locIdxAskedAt', String(Date.now()));
    showChoice(T(idxStale ? 'locStaleTitle' : 'locAskTitle'),
               T(idxStale ? 'locStaleBody' : 'locAskBody'), [
      {label: T('locAskInit'), cb: function(){ goInitIndex(); }},
      {label: T('locAskDirect'), cb: function(){ doLocate(pkg, label, force, c, now); }},
      {label: T('cancel'), cb: function(){}}
    ]);
    return;
  }
  doLocate(pkg, label, force, c, now);
});

/* Only an acknowledged native save can mark a scan complete. */
function markIdxDone(at,count){
  if (!(at>0 && count>0)) return false;
  if (at<=idxNotified || at<idxAt) return true;
  idxNotified=idxAt=at;
  try { localStorage.setItem('idxAt',String(at));localStorage.setItem('idxAck',String(at)); } catch(e){}
  idxReady=true;idxPartial=false;
  updateIdxAt();updateIdxHint();
  openSettings();
  load(true);
  return true;
}
window.__idxDone=markIdxDone;

/* 显示索引的年龄：「上次完成：3 天前」 */
function updateIdxAt(){
  var el = document.getElementById('idxAt');
  if (!el) return;
  if (!idxAt){ el.textContent = ''; return; }
  var sec = Math.max(0, (Date.now() - idxAt) / 1000);
  var txt;
  if (sec < 3600) txt = T2('idxAgeMin', {n: Math.max(1, Math.round(sec / 60))});
  else if (sec < 86400) txt = T2('idxAgeHour', {n: Math.round(sec / 3600)});
  else txt = T2('idxAgeDay', {n: Math.floor(sec / 86400)});
  el.textContent = txt;
}

/* 索引引导条：没索引 / 索引没建完时挂在列表上方，点一下直接进设置页。
   🔴 以前这两种情况是「静默」的：应用没有定位按钮、或者点了定位要翻两分钟，
      用户完全不知道为什么（实测被问到「为什么有些应用没有定位按钮」）。 */
/* 注入被系统拒绝：把本地化文案交给 Java，同时弹系统 Toast + 发一条通知
   （通知点一下直接跳到开发者选项）。只弹 Toast 不够 —— 它一两秒就没了，
   用户去设置里开完开关、重启回来，早忘了说过什么。 */
function hintInjectBlocked(){
  // 🔴 用应用内提示条而不是系统 Toast：系统 Toast 只有两行，
  //    「允许通过 USB 调试修改权限或模拟点击」这句必然被截成「…修改修…」，
  //    用户根本看不出该开哪个开关（实测截图确认）。应用内这条能整段换行。
  toast(T('injectBody'), 9000);
  // 再发一条通知：用户去设置里开完开关、重启回来，通知还在，点一下直接跳开发者选项
  try {
    if (window.Bridge && window.Bridge.hintinject) {
      window.Bridge.hintinject(0, JSON.stringify(
        {title: T('injectTitle'), text: T('injectText'), body: T('injectBody')}));
    }
  } catch (e) {}
}

function updateIdxHint(){
  var el = document.getElementById('idxHint');
  if (!el) return;
  if(HAS_BRIDGE&&weeklyHint&&localStorage.getItem('weeklyHintOff')!==String(weeklyHint.at)){
    var hint=weeklyHint,parts=[];
    if(hint.a)parts.push(ot('建议归档 '+hint.a+' 项','Archive '+hint.a));
    if(hint.r)parts.push(ot('建议限制 '+hint.r+' 项','Restrict '+hint.r));
    el.innerHTML=ot('每周体检 · ','Weekly check · ')+parts.join(' · ')+
      ' <b>'+ot('查看建议','Review')+'</b><span class="hint-off">'+ot('本次忽略','Skip this time')+'</span>';
    el.style.display='';
    bindIdxHint(el,'weeklyHintOff',optOpen,String(hint.at));return;
  }
  if(HAS_BRIDGE && optSeen===false && localStorage.getItem('optHintOff')!=='1'){
    el.innerHTML=ot('还未进行系统体检，<b>去体检</b>','No system check yet. <b>Check now</b>')
      +'<span class="hint-off">'+T('idxHintOff')+'</span>';
    el.style.display='';bindIdxHint(el,'optHintOff',optOpen);return;
  }
  var idxOff = localStorage.getItem('idxHintOff') === '1';
  if (!idxOff && !idxReady){
    el.innerHTML = T('idxHintNone') + '<span class="hint-off">' + T('idxHintOff') + '</span>';
    el.style.display = '';
    bindIdxHint(el, 'idxHintOff', openSettings);
    return;
  }
  if (!idxOff && idxPartial){
    el.innerHTML = T('idxHintPartial') + '<span class="hint-off">' + T('idxHintOff') + '</span>';
    el.style.display = '';
    bindIdxHint(el, 'idxHintOff', openSettings);
    return;
  }
  if (HAS_BRIDGE && safeDictKnown && !safeDictDownloaded && localStorage.getItem('safeHintOff') !== '1'){
    el.innerHTML = T('safeHintNone') + '<span class="hint-off">' + T('idxHintOff') + '</span>';
    el.style.display = '';
    bindIdxHint(el, 'safeHintOff', goRulesDownload);
    return;
  }
  el.style.display = 'none';
  el.onclick = null;
}

/* 整条点击 = 跳转目标页；点「不再提示」= 永久关掉本项，并立即让位于下一条待展示引导 */
function bindIdxHint(el, offKey, onTap, offValue){
  el.onclick = onTap;
  var off = el.querySelector('.hint-off');
  if (off) off.onclick = function(e){
    if (e) { e.preventDefault(); e.stopPropagation(); }
    localStorage.setItem(offKey, offValue||'1');
    updateIdxHint();
    return false;
  };
}

/* 从横幅直达「规则与权限」页并自动展开更新卡片 + 脉冲高亮「下载」按钮 */
function goRulesDownload(){
  openRules(true);
  setTimeout(function(){
    var b = document.getElementById('safeSyncBtn');
    if (!b) return;
    b.classList.remove('pulse');
    void b.offsetWidth;
    b.classList.add('pulse');
    setTimeout(function(){ b.classList.remove('pulse'); }, 4500);
  }, 200);
}

/* 跳到设置页并把「开始」按钮脉冲几下，引导点击 */
function goInitIndex(){
  openSettings();
  setTimeout(function(){
    var b = document.getElementById('idxBtn');
    if (!b) return;
    try { b.scrollIntoView({block: 'center', behavior: 'smooth'}); } catch (e) {}
    b.classList.remove('pulse');
    void b.offsetWidth;              // 强制重排，让动画能重放
    b.classList.add('pulse');
    setTimeout(function(){ b.classList.remove('pulse'); }, 4500);
  }, 350);
}

function doLocate(pkg, label, force, c, now){

  // 🔴 不再用「缓存坐标直接长按」抄近路。
  //    桌面一改（拖图标、装新应用、开关文件夹），旧坐标就落到空白处，
  //    表现是「定位偏了，长按变成了长按桌面」。坐标必须每次 dump 现取。
  //    缓存里的 page 只当页号提示传给后端，省一次索引读取。
  // 🔴 没有索引时定位要遍历整个桌面（实测 47 秒）。这期间界面上只有底部一个
  //    很小的「正在寻找应用 Ns」计时，用户很容易以为「点了没反应」。
  //    5 秒还没结果就补一句明确的说明，告诉他为什么慢、怎么变快。
  var slowTip = null;
  if (!idxReady){
    slowTip = setTimeout(function(){
      toast(T('locSlowTip'), 4200);
    }, 5000);
  }
  fetch('/api/locate', {method:'POST', headers:{'Content-Type':'application/json'},
                        body: JSON.stringify({label: label, hint: T('locating'),
                                              page: (c && c.page) || -1,
                                              found: T('locFound'), nf: T('locNotFound'),
                                              pkg: pkg || ''})})
    .then(function(r){ return r.json(); })
    .then(function(d){
      if (slowTip) clearTimeout(slowTip);
      if (d && d.needA11y){
        askA11yChoice(false, null, !!d.adbOk, function(){ doLocate(pkg, label, force, c, now); });
        return;
      }
      if (d && d.bridgeError){ toast(T2('idxBridgeErr', {m: d.bridgeError}), 6000); return; }
      if (d && d.needInject){ hintInjectBlocked(); return; }
      if (d && d.found){
        locCache[pkg] = {page: d.page, t: Date.now()};
        try { localStorage.setItem('locCache', JSON.stringify(locCache)); } catch (e) {}
      } else {
        delete locCache[pkg];
        try { localStorage.setItem('locCache', JSON.stringify(locCache)); } catch (e) {}
      }
    })
    .catch(function(){ if (slowTip) clearTimeout(slowTip); });
}

document.getElementById('q').addEventListener('input', render);

document.getElementById('btnFreezeSel').addEventListener('click', function(){
  if (busy) { toast(T('tBusy')); return; }
  if (this.getAttribute('data-mode') === 'shortcut'){
    var archivedSel = apps.filter(function(a){ return keep.has(a.pkg) && a.frozen && !a.disabledOnly; });
    if (!archivedSel.length){ toast(T('tNoArchived')); return; }
    var withIcon = archivedSel.filter(function(a){ return !!a.has_icon; });
    if (!withIcon.length){ toast(T('tNoIconShortcut')); return; }
    runShortcut(archivedSel.map(function(a){ return a.pkg; }));
    return;
  }
  var sel = apps.filter(function(a){ return keep.has(a.pkg) && !a.frozen; });
  if (!sel.length||sel.some(function(a){return a.archiveProtected||a.safe==='u';})){toast(T('tNoArchivable'));return;}
  var hasRisk = sel.some(function(a){ return a.safe === 'u' || a.safe === 'e'; });
  if (!hasRisk){
    askConfirm(T2('cfmArchive', {n: sel.length}), function(){
      run('/api/freeze', sel.map(function(a){ return a.pkg; }), T('archive'));
    });
    return;
  }
  var allPkgs = sel.map(function(a){ return a.pkg; });
  fetch('/api/safetycheck', {method:'POST', headers:{'Content-Type':'application/json'},
        body: JSON.stringify({pkgs: allPkgs, lang: lang() === 'en' ? 'en' : 'zh'})})
    .then(function(r){ return r.json(); })
    .then(function(d){
      var crit = (d && d.critical) || [];
      var risky = (d && d.risky) || [];
      var safePkgs = (d && d.safe_pkgs) || [];
      var warnItems = crit.concat(risky);
      if (!warnItems.length){
        askConfirm(T2('cfmArchive', {n: sel.length}), function(){
          run('/api/freeze', allPkgs, T('archive'));
        });
        return;
      }
      var lines = [T('sfWarnIntro'), ''];
      var showN = Math.min(warnItems.length, 6);
      for (var i = 0; i < showN; i++){
        var it = warnItems[i];
        var tag = it.level === 'u' ? '[' + T('sfU') + ']' : '[' + T('sfE') + ']';
        var nm = appLabelOf(it.pkg);
        var desc = (it.desc || '').slice(0, 72);
        lines.push(tag + ' ' + nm + ' (' + it.pkg + ')' + (desc ? ' — ' + desc : ''));
      }
      if (warnItems.length > showN) lines.push(T2('sfWarnMore', {n: warnItems.length - showN}));
      var btns = [];
      if (safePkgs.length > 0){
        btns.push({
          label: T2('sfWarnSkip', {n: safePkgs.length}),
          cb: function(){ run('/api/freeze', safePkgs, T('archive')); }
        });
        btns.push({
          label: T('sfWarnForce'),
          cb: function(){ run('/api/freeze', allPkgs, T('archive')); }
        });
        btns.push({label: T('cancel'), cb: null});
      } else {
        btns.push({label: T('sfWarnCancelSafe'), cb: null});
        btns.push({
          label: T('sfWarnForce'),
          cb: function(){ run('/api/freeze', allPkgs, T('archive')); }
        });
      }
      showChoice(T('sfWarnArchTitle'), escHtml(lines.join('\n')), btns);
    })
    .catch(function(){
      askConfirm(T2('cfmArchive', {n: sel.length}), function(){
        run('/api/freeze', allPkgs, T('archive'));
      });
    });
});

function runShortcut(pkgs){
  var word = T('pinShortcut');
  busy = true;
  setBusy(true);
  document.getElementById('stat').textContent = T2('running', {n: pkgs.length});
  fetch('/api/shortcut', {method:'POST', headers:{'Content-Type':'application/json'},
                          body: JSON.stringify({pkgs: pkgs})})
    .then(function(r){ return r.json(); })
    .then(function(d){
      busy = false; setBusy(false);
      if (d && (d.need_perm === true || d.supported === false)){
        updateStat();
        updateActions();
        render();
        askConfirm(T('cfmShortcutPerm'), function(){
          fetch('/api/opensetting', {method:'POST', headers:{'Content-Type':'application/json'},
                                     body: JSON.stringify({k:'shortcut'})});
        });
        return;
      }
      var failed = (d && d.fail) || [];
      for (var i = 0; i < pkgs.length; i++){
        if (failed.indexOf(pkgs[i]) < 0) keep.delete(pkgs[i]);
      }
      saveKeep();
      var okCount = (d && d.ok) || 0;
      var skipCount = (d && d.skipped_no_icon) || 0;
      if (okCount === 0 && skipCount > 0 && !failed.length){
        toast(T('tNoIconShortcut'));
      } else {
        var msg = T2('tDone', {w: word, ok: okCount});
        if (failed.length) msg += T2('tDoneFail', {n: failed.length});
        if (skipCount > 0) msg += T2('tShortcutSkip', {n: skipCount});
        toast(msg);
      }
      updateStat();
      updateActions();
      render();
    })
    .catch(function(e){
      busy = false; setBusy(false);
      updateStat();
      toast(T2('tRunFail', {w: word, m: e}));
    });
}

document.getElementById('btnRestrict').addEventListener('click', function(){
  if (busy) { toast(T('tBusy')); return; }
  var sel = apps.filter(function(a){ return keep.has(a.pkg) && !a.frozen; });
  if(HAS_BRIDGE){
    if(sel.length===1&&this.getAttribute('data-settings')===sel[0].pkg&&restrictionReason(sel[0].restrictionGuard)){
      openPolicySettings(sel[0].pkg);return;
    }
    sel=sel.filter(function(a){return !restrictionReason(a.restrictionGuard)||manualPackageLimit(a);});
  }
  if (!sel.length){ toast(T('tPickRestrict')); return; }
  var hasCrit = sel.some(function(a){ return a.safe === 'u'; });
  if (!hasCrit){
    askConfirm(T2('cfmRestrict', {n: sel.length}), function(){
      run('/api/restrict', sel.map(function(a){ return a.pkg; }), T('restrict'));
    });
    return;
  }
  var allPkgs = sel.map(function(a){ return a.pkg; });
  fetch('/api/safetycheck', {method:'POST', headers:{'Content-Type':'application/json'},
        body: JSON.stringify({pkgs: allPkgs, lang: lang() === 'en' ? 'en' : 'zh'})})
    .then(function(r){ return r.json(); })
    .then(function(d){
      var crit = (d && d.critical) || [];
      if (!crit.length){
        askConfirm(T2('cfmRestrict', {n: sel.length}), function(){
          run('/api/restrict', allPkgs, T('restrict'));
        });
        return;
      }
      var nonCrit = sel.filter(function(a){ return a.safe !== 'u'; }).map(function(a){ return a.pkg; });
      var lines = [T('sfWarnRestIntro'), ''];
      var showN = Math.min(crit.length, 6);
      for (var i = 0; i < showN; i++){
        var it = crit[i];
        var desc = (it.desc || '').slice(0, 72);
        lines.push('[' + T('sfU') + '] ' + appLabelOf(it.pkg) + ' (' + it.pkg + ')' + (desc ? ' — ' + desc : ''));
      }
      if (crit.length > showN) lines.push(T2('sfWarnMore', {n: crit.length - showN}));
      var btns = [];
      if (nonCrit.length > 0){
        btns.push({
          label: T2('sfWarnSkipRest', {n: nonCrit.length}),
          cb: function(){ run('/api/restrict', nonCrit, T('restrict')); }
        });
        btns.push({
          label: T('sfWarnForceRest'),
          cb: function(){ run('/api/restrict', allPkgs, T('restrict')); }
        });
        btns.push({label: T('cancel'), cb: null});
      } else {
        btns.push({label: T('sfWarnCancelSafe'), cb: null});
        btns.push({
          label: T('sfWarnForceRest'),
          cb: function(){ run('/api/restrict', allPkgs, T('restrict')); }
        });
      }
      showChoice(T('sfWarnRestTitle'), escHtml(lines.join('\n')), btns);
    })
    .catch(function(){
      askConfirm(T2('cfmRestrict', {n: sel.length}), function(){
        run('/api/restrict', allPkgs, T('restrict'));
      });
    });
});

document.getElementById('btnUnrestrict').addEventListener('click', function(){
  if (busy) { toast(T('tBusy')); return; }
  var sel = apps.filter(function(a){ return keep.has(a.pkg) && canUndoPolicy(a); });
  if (!sel.length){ toast(T('tPickUnrestrict')); return; }
  var defaults=HAS_BRIDGE ? sel.filter(function(a){return !a.managed;}).map(function(a){return a.pkg;}) : [];
  var msg=T2('cfmUnrestrict', {n:sel.length});
  if(defaults.length)msg=policyText(
    '解除 '+sel.length+' 个应用的限制？其中 '+defaults.length+' 个没有原值记录，只将明确受限的后台运行项恢复为系统默认。其余按记录恢复。无法安全处理时打开应用的系统设置。',
    'Unrestrict '+sel.length+' apps? For '+defaults.length+' without original settings, reset only confirmed background blocks to Android defaults. Restore the others from their saved values. Open app settings if needed.');
  askConfirm(msg,function(){
    run('/api/unrestrict',sel.map(function(a){return a.pkg;}),T('unrestrict'),defaults);
  });
});

document.getElementById('btnUnfreeze').addEventListener('click', function(){
  if (busy) { toast(T('tBusy')); return; }
  var sel = apps.filter(function(a){ return keep.has(a.pkg) && a.frozen; });
  if (!sel.length){ toast(T('tNoArchived')); return; }
  askConfirm(T2('cfmRelease', {n: sel.length}), function(){
    run('/api/unfreeze', sel.map(function(a){ return a.pkg; }), T('release'));
  });
});

function run(url, pkgs, word){
  if(busy)return;
  var policy=url==='/api/restrict'||url==='/api/unrestrict',settled=false;
  var defaults=arguments[3]||[];
  var packageOnly=[];
  if(HAS_BRIDGE&&url==='/api/restrict'){
    var requested=new Set(pkgs);
    packageOnly=apps.filter(function(a){return requested.has(a.pkg)&&manualPackageLimit(a);}).map(function(a){return a.pkg;});
  }
  beginPolicy();
  busy = true;
  setBusy(true);
  document.getElementById('stat').textContent = T2('running', {n: pkgs.length});
  fetch(url, {method:'POST', headers:{'Content-Type':'application/json'},
              body: JSON.stringify({pkgs:pkgs,defaults:defaults,packageOnly:packageOnly})})
    .then(function(r){ return r.json(); })
    .then(function(d){
    settled=true;endPolicy();
    busy = false; setBusy(false);
    if(!checkedBatch(d,pkgs,policy)){
      toast(d&&d.adb_ok===false?T('tAdbNoRun'):policyLabel('unknown'),3200);
      load(true,true);return;
    }
    var failed = d.fail;
      var okSet = new Set();
      for (var i = 0; i < pkgs.length; i++){
        if (failed.indexOf(pkgs[i]) < 0){
          keep.delete(pkgs[i]);
          okSet.add(pkgs[i]);
        }
      }
      saveKeep();
    if(policy&&HAS_BRIDGE){
      apps.forEach(function(it){
        var r=d.results[it.pkg];if(!r)return;
        if(typeof r.managed==='boolean')it.managed=r.managed;
        if(!r.ok && r.actual)it.restricted=!!r.residual;
        if(!r.ok)it.policy=r.state;
        else it.policy=url==='/api/restrict'?r.state:r.residual?'partial':'';
      });
      render();updateActions();
    }
      if (okSet.size > 0 && apps.length){
        var changed = false;
        for (var j = 0; j < apps.length; j++){
          var it = apps[j];
          if (!it || !okSet.has(it.pkg)) continue;
          if (url === '/api/restrict'){ it.restricted = true; changed = true; }
          else if (url === '/api/unrestrict'){
            it.restricted=!!(HAS_BRIDGE && d.results[it.pkg].residual);changed=true;
          }
          else if (url === '/api/freeze'){ it.frozen = true; changed = true; }
          else if (url === '/api/unfreeze'){ it.frozen = false; it.suspended = false; it.awake=false;it.disabledOnly=0;changed = true; }
        }
        if (changed){
          var fCnt = 0, rCnt = 0;
          for (var k = 0; k < apps.length; k++){
            if (apps[k].frozen&&!apps[k].disabledOnly) fCnt++;
            if (apps[k].restricted) rCnt++;
          }
          lastFrozen = fCnt;
          lastRestricted = rCnt;
          updateStat();
          render();
        }
      }
      var msg = T2('tDone', {w: word, ok: d.ok});
      if(policy&&HAS_BRIDGE){
        msg=policySummary(d,failed,url==='/api/unrestrict');
        var blocked=failed.filter(function(pkg){return d.results[pkg].openSettings;});
        if(url==='/api/unrestrict' && blocked.length){
          // One system page only, even for mixed batches. Retain the other affected selections.
          openPolicySettings(blocked[0]);
        }
      }else if(failed.length)msg+=T2('tDoneFail',{n:failed.length});
      if(HAS_BRIDGE&&url==='/api/unfreeze'&&failed.length)restoreHelp(d);
      toast(msg);
      if(policy && HAS_BRIDGE && !failed.length && typeof saveCache==='function' && !loadBusy && !statsBusy){
        saveCache({apps:apps,frozen:lastFrozen,restricted_count:lastRestricted,idx_at:idxAt,idx_partial:idxPartial});
      }else load(true,true);
    })
    .catch(function(e){
    if(!settled)endPolicy();
    busy=false;setBusy(false);load(true,true);
      toast(T2('tRunFail', {w: word, m: e}));
    });
}

function setBusy(b){
  // 刷新按钮始终可用（断了也要能重试）；操作按钮按勾选内容重新判定
  updateActions();
  var r = document.getElementById('btnRefresh');
  if (r) r.disabled = b;
}

document.querySelectorAll('#sortbar .seg').forEach(function(btn){
  btn.classList.toggle('on', btn.getAttribute('data-sort') === sortMode);
  btn.addEventListener('click', function(){
    var m = btn.getAttribute('data-sort');
    if (m === sortMode) return;
    sortMode = m;
    localStorage.setItem('sortMode', m);
    document.querySelectorAll('#sortbar .seg').forEach(function(b){ b.classList.remove('on'); });
    btn.classList.add('on');
    if (m === 'idle' && !idleMap) { ensureIdle(render); return; }
    if ((m==='mem'||m==='power')&&!hasPss&&!statsBusy)load(true);else render();
  });
});

document.getElementById('info').addEventListener('click', function(e){
  if (e.target && e.target.id === 'clearSel') {
    keep.clear();
    saveKeep();
    render();
    toast(T('tCleared'));
  }
});

document.getElementById('btnRefresh').addEventListener('click', function(){
  if (busy) { toast('正在处理，请稍候'); return; }
  load(true,true);
});

/* 点电池信息看明细 */
document.getElementById('battery').addEventListener('click', showBatteryInfo);

/* Android reads the ROM capabilities before exposing a direct toggle. */
var perfBusy=false,perfCurrent=false,perfDirect=!HAS_BRIDGE,perfBox=document.getElementById('perfChk');
function showPower(d){
  if(perfBusy||!d)return;
  if(HAS_BRIDGE&&typeof d.modeDirect!=='boolean')return;
  perfDirect=!HAS_BRIDGE||(d.modeDirect===true||d.compat===true)&&typeof d.perf==='boolean';
  perfCurrent=perfDirect&&!!d.perf;
  perfBox.checked=perfCurrent;
  perfBox.disabled=!perfDirect;
  perfBox.setAttribute('aria-label',T('perfTip'));
  document.getElementById('perfSwitch').style.display='';
}
function readPower(){
  if(!HAS_BRIDGE||perfBusy)return;
  var guard=uiGuard;
  tunePost('powerState').then(function(d){
    if(guard===uiGuard)showPower(d&&typeof d.modeDirect==='boolean'?d:{modeDirect:false});
  }).catch(function(){if(guard===uiGuard)showPower({modeDirect:false});});
}
function openDeviceBattery(){
  function help(){toast(ot('请打开系统设置，进入电池页面','Open Battery in system settings'));}
  fetch('/api/opensetting',{method:'POST',headers:{'Content-Type':'application/json'},body:JSON.stringify({k:'deviceBattery'})})
    .then(function(r){return r.json();}).then(function(d){if(!d||!d.ok)help();}).catch(help);
}
function setPower(key,cb,panel){
  var on=cb.checked;
  cb.checked=key==='perf'?perfCurrent:!!(tuneData&&tuneData[key]);
  if(perfBusy||!perfDirect)return;
  uiGuard++;perfBusy=true;perfBox.disabled=cb.disabled=true;
  function finish(){
    uiGuard++;perfBusy=false;cb.disabled=false;perfBox.disabled=!perfDirect;
  }
  var p=panel?tunePost(key+'='+(on?'1':'0')):
    fetch('/api/perf',{method:'POST',headers:{'Content-Type':'application/json'},body:JSON.stringify({on:on})})
      .then(function(r){return r.json();});
  p.then(function(d){
    finish();
    if(!HAS_BRIDGE&&d&&typeof d.on==='boolean')d.perf=d.on;
    var verified=d&&d.adb_ok!==false&&d[key]===on&&(!HAS_BRIDGE||(d.modeDirect===true||d.compat===true)&&d.modeResult==='verified');
    if(d&&(!HAS_BRIDGE||typeof d.modeDirect==='boolean')){
      showPower(d);
      if(tuneData){
        ['modeDirect','modeRom','perf','balanced','save','compat','boostOn','boostReason'].forEach(function(k){tuneData[k]=d[k];});
        if(document.getElementById('tune').classList.contains('show'))renderTune();
      }
    }
    if(!HAS_BRIDGE&&verified)localStorage.setItem('perf',perfCurrent?'1':'0');
    if(!verified){
      var reason=d&&d.modeResult;
      toast(reason==='protected'?ot('温控或电量保护中，已暂停','Paused due to heat or low battery'):
            reason==='busy'?ot('另一版本正在使用性能模式','Performance mode is active in the other edition'):
            reason==='offline'?T('connFail'):T('tPerfNoAdb'));
      if(!d||reason==='error'||!reason)readPower();
    }else if(key==='perf')toast(T(on?'tPerfOn':'tPerfOff'));
  }).catch(function(){finish();toast(T('tPerfNoAdb'));readPower();});
}
perfBox.addEventListener('change',function(){setPower('perf',this,false);});
if(HAS_BRIDGE){
  readPower();
  document.addEventListener('visibilitychange',function(){if(!document.hidden)readPower();});
}else showPower({perf:localStorage.getItem('perf')==='1'});

/* ---------- 性能调优面板 ---------- */
var tuneData=null;
var bootEpoch=0, bootBusy=false, bootPoll=0, bootResult='', bootSeen='';
var bootExpanded=false;
var bootActing=false,bootPendingRefresh=false;
window.__bootSettingsReturn=function(){
  var pane=document.getElementById('tune');
  if(pane&&pane.classList.contains('show')){
    bootResult='';
    bootQuery('state');
  }
};
function bootNeedsPair(s){
  return !s.paired||!s.verifiedAt||['revoked','retry','mdns_timeout','pair_failed'].indexOf(s.phase)>=0;
}
function bootSetting(key){
  if(bootBusy||bootActing||document.hidden)return;
  var s=tuneData&&tuneData.recovery;
  if(!s||!s.supported)return;
  var tx=policyText;
  function option(c,e,fn){return {label:tx(c,e),cb:fn};}
  function choice(c,e,body,items){
    showChoice(tx(c,e),body,items.concat([option('取消','Cancel',null)]));
  }
  function guide(){showGuide();}
  function pairNow(){
    if(bootPoll){toast(T('tBusy'));return;}
    askConfirm(tx('即将前往系统无线调试。请自行确认网络授权，配对仅属于当前版本。','Open Android wireless debugging? Confirm network trust yourself.'),function(){
      document.getElementById('tune').classList.remove('show');
      startPairing();
    });
  }
  function requestLocal(){
    if(bootActing||document.hidden)return;
    bootActing=true;
    fetch('/api/requestapproval',{method:'POST'}).then(function(r){return r.json();}).then(function(r){
      bootActing=false;
      if(r&&r.state==='ok'){load(true,true);bootQuery('state');return;}
      bootQuery('state');
      toast(tx('未建立连接。请核对调试授权或使用无线配对。','Unable to connect. Check authorization or pair wirelessly.'),4200);
    }).catch(function(){bootActing=false;toast(T('connFail'));});
  }
  function restoreLocal(){
    if(bootActing||document.hidden)return;
    bootActing=true;
    bootResult=tx('正在恢复本机 ADB…','Restoring local ADB…');paintBoot();
    fetch('/api/recoveradb',{method:'POST'}).then(function(r){return r.json();}).then(function(r){
      bootActing=false;
      bootResult=r&&r.recovered?T('bannerRecoverOk'):recoveryWord(r&&r.status);
      toast(bootResult,3500);bootQuery('state');
      if(r&&r.recovered)load(true,true);
    }).catch(function(){bootActing=false;bootResult=T('connFail');paintBoot();});
  }
  function local(){
    var opts=[];
    if(s.paired&&s.hasPerm&&s.wifiConnected)opts.push(option('恢复本机 ADB','Restore local ADB',restoreLocal));
    opts.push(option('请求 ADB 授权','Request ADB approval',requestLocal));
    opts.push(option('无线配对','Pair wirelessly',pairNow));
    opts.push(option('电脑连接指南','Connect with a computer',guide));
    choice('连接本机 ADB','Connect local ADB',tx('若已开启本机调试端口，可请求一次授权。只确认由你发起的系统提示。尚未建立通道时，可选无线配对或电脑连接。','Request approval once if the local port is active. Review the system prompt. Otherwise pair wirelessly or use a computer.'),opts);
  }
  function manual(reason){
    var offline=reason==="offline";
    var pkg=s.edition==='multi'?'com.henry.appmanager.multi':'com.henry.appmanager';
    var why=offline?tx('尚未连接可用通道。先连接本机 ADB，再回来申请。','Connect local ADB before requesting the permission.'):
      tx('未确认授权成功。系统可能拒绝了请求，或调试连接已中断。','Permission was not confirmed. Android may have rejected the request or the connection may have dropped.');
    if(reason==='denied')why=tx('系统拒绝授予安全设置权限。请检查开发者选项中的调试授权限制，或咨询设备管理员。','Android denied this grant. Check debugging restrictions in Developer options or contact your device administrator.');
    if(reason==='timeout'||reason==='transport'||reason==='untrusted')why=tx('调试连接未能完成请求，请先检查本机 ADB。','The debugging connection did not complete the request. Check local ADB first.');
    if(reason==='package')why=tx('系统没有识别当前版本的权限声明，请核对安装包。','Check the installed edition and permission declaration.');
    if(s.usbDebug===0)why+='\n'+tx('检测到 USB 调试关闭。如需电脑连接，请在开发者选项中手动开启，并只确认可信电脑。','USB debugging appears off. To use a computer, enable it in Developer options and approve only a trusted computer.');
    var text=why+'\n\n'+tx('此权限不能在普通权限页开启。也可以用已获授权的电脑对当前版本执行以下命令，再点「重新检测」。','This permission has no regular Android toggle. On an authorized computer, run the command for this edition, then tap Check.')+
     '<code style="display:block;text-align:left;white-space:pre-wrap;overflow-wrap:anywhere;user-select:text;-webkit-user-select:text;margin-top:10px">adb shell pm grant '+pkg+' android.permission.WRITE_SECURE_SETTINGS</code>';
    choice('设置写入权限','Secure settings permission',text,[option('连接本机 ADB','Connect local ADB',local),option('开发者选项','Developer options',function(){open('dev');})]);
  }
  function open(action){
    if(bootActing||document.hidden)return;
    bootActing=true;
    var perm=action==='grant';
    if(perm){bootResult=tx('正在核对设置写入权限…','Checking secure settings access…');paintBoot();}
    fetch('/api/bootsetup',{method:'POST',body:JSON.stringify({action:action,lang:lang()})})
     .then(function(r){return r.json();}).then(function(r){
       bootActing=false;
       var result=r&&r.result;
       if(!perm&&bootPendingRefresh)bootQuery('state');
       if(perm){
         bootResult=result==='granted'?tx('设置写入权限已授予','Secure settings permission granted'):
           result==='cancel'?tx('已取消申请','Request cancelled'):result==='busy'?T('tBusy'):tx('权限未就绪','Permission not confirmed');
         bootQuery('state');
         if(['denied','offline','unconfirmed','timeout','failed','package','transport','untrusted'].indexOf(result)>=0)manual(result);
         else toast(bootResult);
       }else if(result==='unavailable'||result==='busy'||!result){
         toast(result==='busy'?T('tBusy'):tx('无法跳转，请在系统设置中搜索对应项目。','Open Android Settings and search for this option.'),4000);
       }
     }).catch(function(){bootActing=false;bootResult=T('connFail');paintBoot();toast(bootResult);});
  }
  if(key==='grant'){if(!s.hasPerm)open('grant');return;}
  if(key==='wifi'){open('wifi');return;}
  if(key==='local'){local();return;}
  if(key==='pair'){
    if(bootPoll){toast(T('tBusy'));return;}
    if(s.hasFile&&s.wireless&&s.phase!=='revoked'){
      choice('验证无线配对','Verify wireless pairing',tx('可先用现有配对验证连接，无需重复配对。','Check the existing pairing before pairing again.'),[
       option('重新检测','Check',function(){bootQuery('check');}),option('重新配对','Pair again',pairNow)]);
    }else pairNow();
    return;
  }
  if(key==='wireless'){
    choice('无线调试','Wireless debugging',tx('在开发者选项中找到「无线调试」，按系统提示确认可信网络。已连接本机 ADB 时，平时可以保持关闭。','Find Wireless debugging in Developer options and review the network prompt. It can stay off when local ADB is connected.'),[
      option('前往设置','Open settings',function(){open('wireless');}),option('连接 WLAN','Wi-Fi settings',function(){open('wifi');})]);
    return;
  }
  if(key==='dev'){
    choice('开发者选项','Developer options',tx('若找不到开发者选项，请在「关于手机」中连续点按版本号 7 次。部分机型的入口在「软件信息」内。','If Developer options is hidden, open About phone and tap Build number seven times. Some phones place it under Software information.'),[
      option('开发者选项','Developer options',function(){open('dev');}),option('关于手机','About phone',function(){open('about');})]);
  }
}
function recoveryWord(key){
  var words={
    pairing:['等待系统配对','Waiting for Android'],discovering:['配对完成 · 正在发现端口','Paired · locating service'],
    checking:['正在验证调试连接','Checking connection'],verified:['无线连接已验证','Wireless verified'],
    complete:['连接与权限核验完成','Connection and permission verified'],retry:['连接待复核，配对记录已保留','Connection needs verification'],
    mdns_timeout:['未发现连接端口','Service not found'],revoked:['系统已撤销配对','Pairing revoked'],
    permission:['调试已连接 · 权限未就绪','Connected · permission missing'],pair_failed:['本次配对未完成','Pairing incomplete'],
    no_perm:['缺少设置写入权限','Settings permission missing'],waiting_wifi:['等待 WLAN','Waiting for Wi-Fi'],
    manager_ok:['管理通道查询通过','Manager verified'],
    quiet:['静默重连未接通','Silent retry offline'],
    no_pair:['尚未配对','Not paired'],untrusted_wifi:['无线调试未保持开启','Wireless debugging did not stay on'],
    wireless_off:['无线调试已关闭，无法在线复验','Wireless debugging off'],
    write_blocked:['上次系统拒绝写入','Last write was blocked'],ok:['恢复成功','Recovered'],
    failed:['上次恢复未完成','Recovery incomplete'],promote_failed:['本机通道未就绪','Local channel unavailable']};
  return words[key]?words[key][lang()==='en'?1:0]:policyText('暂无记录','No history');
}
function bootState(s){
  if(!s.supported)return policyText('需要 Android 11 或更高版本','Android 11+ required');
  if(!s.enabled)return policyText('已关闭','Off');
  if(s.recovering)return policyText('正在恢复','Restoring');
  if(s.dev===false&&!s.paired)return policyText('已开启 · 请核对开发者选项','On · check developer options');
  if(!s.paired)return s.hasFile?policyText('已开启 · 配对待复核','On · verify pairing'):policyText('已开启 · 等待配对','On · pair first');
  if(!s.hasPerm)return policyText('已开启 · 等待权限','On · permission required');
  if(s.quiet)return s.connected?policyText('仅静默恢复 · 已连接','Silent only · connected'):policyText('仅静默恢复 · 未连接','Silent only · offline');
  if(!s.wifiConnected&&!s.connected)return recoveryWord('waiting_wifi');
  if(s.phase==='retry'||s.phase==='mdns_timeout'||s.phase==='pair_failed')return policyText('已开启 · 连接待核实','On · verify connection');
  if(!s.connected&&s.status==='untrusted_wifi')return recoveryWord('untrusted_wifi');
  if(!s.connected)return policyText('已开启 · 本机 ADB 未连接','On · local ADB offline');
  if(!s.verifiedAt)return policyText('已开启 · 待验证无线连接','On · verify wireless');
  return policyText('已开启 · 条件就绪','On · prerequisites met');
}
function bootPanel(s){
  if(!s||!s.supported)return '';
  var tx=policyText, name=s.edition==='multi'?tx('多通道版','Multi'):tx('经典版','Classic');
  function cell(key,title,value,ok){
    var setup=tx('设置','Set up');
    var button=ok?'':'<button type="button" class="br-setup" data-br-action="'+key+'" aria-label="'+escHtml(setup+' · '+title)+'"'+(bootBusy||bootActing?' disabled':'')+'>'+setup+'</button>';
    return '<div class="br-cell'+(ok?'':' br-missing')+'"><span>'+title+'</span><strong class="'+(ok?'br-good':'br-wait')+'">'+escHtml(value)+'</strong>'+button+'</div>';
  }
  var seen=s.verifiedAt?new Date(s.verifiedAt).toLocaleString():tx('未验证','Not verified');
  return '<div class="br-box"><div class="br-head">'
   +'<button type="button" class="br-toggle" id="brToggle" aria-expanded="'+bootExpanded+'" aria-controls="brDetails"><span>'+T('bootRecTitle')+'<span class="br-state">'+escHtml(bootState(s))+'</span></span></button>'
   +'<label class="switch"><input type="checkbox" aria-label="'+escHtml(T('bootRecTitle'))+'" data-tune="boot_recover" '+(s.enabled?'checked ':'')+(bootBusy?'disabled':'')+'><span class="slider"></span></label></div>'
   +'<div id="brDetails"'+(bootExpanded?'':' hidden')+'><div class="br-edition">'+name+' · '+tx('仅本版本生效','This edition only')+'</div><div class="br-grid">'
   +cell('dev',tx('开发者选项','Developer options'),s.dev?tx('已开启','Enabled'):tx('待确认','Check'),!!s.dev)
   +cell('wireless',tx('无线调试','Wireless ADB'),s.wireless?tx('开启','On'):tx('当前关闭','Off'),!!s.wireless)
   +cell('pair',tx('无线配对','Pairing'),!bootNeedsPair(s)?tx('已记录','Recorded'):s.hasFile?tx('待复核','Review'):tx('未配对','Missing'),!bootNeedsPair(s))
   +cell('grant',tx('设置写入权限','Secure settings'),s.hasPerm?tx('已具备','Granted'):tx('缺少','Missing'),!!s.hasPerm)
   +cell('wifi','WLAN',s.wifiConnected?tx('已连接','Connected'):tx('未连接','Offline'),!!s.wifiConnected)
   +cell('local',tx('本机 ADB','Local ADB'),s.connected?tx('已连接','Connected'):tx('未连接','Offline'),!!s.connected)
   +'</div><div class="br-note">'+tx('最近无线验证 · ','Last wireless check · ')+escHtml(seen)
   +'<br>'+tx('上次恢复 · ','Last recovery · ')+escHtml(recoveryWord(s.status))+(s.lastAt?' · '+new Date(s.lastAt).toLocaleString():'')
   +(s.phase?'<br>'+tx('配对进度 · ','Pairing · ')+escHtml(recoveryWord(s.hasPerm&&s.phase==='permission'?'complete':s.phase)):'')
   +'</div><div class="br-head"><label for="brQuiet">'+tx('仅静默恢复','Silent recovery only')+'</label>'
   +'<label class="switch"><input id="brQuiet" type="checkbox" '+(s.quiet?'checked ':'')+((!s.enabled||bootBusy||bootActing)?'disabled':'')+'><span class="slider"></span></label></div>'
   +'<div class="br-note">'+(s.quiet?tx('只连接已开启的通道，不主动打开无线调试。可在首页手动恢复。','Reuse active channels without turning on wireless debugging. Retry from Home.'):tx('若系统多次关闭无线调试，将自动改为仅静默恢复。','Repeated wireless debugging rejections switch recovery to silent only.'))
   +'</div><div class="br-actions"><button class="edit" id="brCheck">'+tx('重新检测','Check')+'</button>'
   +'<button class="edit" id="brPair">'+tx('无线配对','Pair')+'</button><button class="edit" id="brCopy">'+tx('复制摘要','Copy')+'</button>'
   +'<button class="edit" id="tuneRebootBtn">'+T('rebootBtn')+'</button></div>'
   +'<div role="status" id="brResult">'+escHtml(bootResult)+'</div></div></div>';
}
function paintBoot(){
  var host=document.getElementById('bootPanel');
  if(!host||!tuneData)return;
  host.innerHTML=bootPanel(tuneData.recovery);
  wireBoot(tuneData); bindReboot(tuneData);
}
function bootQuery(action){
  if(!HAS_BRIDGE)return;
  if(bootBusy||bootActing){if(action==='state')bootPendingRefresh=true;return;}
  bootPendingRefresh=false;
  var id=++bootEpoch;
  bootBusy=true;
  if(action!=='state'){bootResult=policyText('正在核验…','Checking…');paintBoot();}
  return fetch('/api/bootcheck',{method:'POST',body:JSON.stringify({action:action})}).then(function(r){return r.json();}).then(function(s){
    if(id!==bootEpoch)return;
    if(!s||!s.ok)throw Error('state');
    bootBusy=false;
    if(tuneData){
      tuneData.recovery=s;tuneData.boot_recover_ready=s.ready;tuneData.boot_recover=s.enabled;
      tuneData.boot_recover_connected=s.connected;
    }
    if(action==='check')bootResult=recoveryWord(s.probe);
    if(s.hasPerm&&s.phase==='permission')s.phase='complete';
    if(action==='on'||action==='off')bootResult=s.enabled===(action==='on')?bootState(s):policyText('开关未保存','Not saved');
    if(action==='quiet'||action==='auto'){
      bootResult=s.quiet===(action==='quiet')?bootState(s):policyText('开关未保存','Not saved');
      load(true,true);
    }
    if(bootPoll && !s.pairActive && ['complete','permission','verified','retry','mdns_timeout','pair_failed','revoked'].indexOf(s.phase)>=0){
      clearInterval(bootPoll);bootPoll=0;bootResult=recoveryWord(s.phase);
      renderChan();
      if(s.paired || s.connected)load(true);
    } else if(bootPoll&&s.phase!==bootSeen){
      bootSeen=s.phase;
      if(s.phase && s.phase!=='retry')toast(recoveryWord(s.phase),2500);
    }
    paintBoot();
    if(bootPendingRefresh)bootQuery('state');
  }).catch(function(){bootBusy=false;bootResult=policyText('未取得状态，请重新检测','Retry check');paintBoot();});
}
function watchPair(){
  clearInterval(bootPoll);bootSeen='';bootResult=recoveryWord('pairing');
  var until=Date.now()+170000;
  bootPoll=setInterval(function(){
    if(Date.now()>until){clearInterval(bootPoll);bootPoll=0;renderChan();return;}
    if(!document.hidden)bootQuery('state');
  },1800);
}
function wireBoot(d){
  var toggle=document.getElementById('brToggle'), details=document.getElementById('brDetails');
  if(toggle&&details)toggle.onclick=function(){
    bootExpanded=!bootExpanded;
    details.hidden=!bootExpanded;
    toggle.setAttribute('aria-expanded',String(bootExpanded));
  };
  if(details&&details.querySelectorAll){
    var controls=details.querySelectorAll('[data-br-action]');
    for(var i=0;i<controls.length;i++)controls[i].onclick=function(e){
      if(e.isTrusted&&!this.disabled)bootSetting(this.getAttribute('data-br-action'));
    };
  }
  var ck=document.getElementById('brCheck'),pair=document.getElementById('brPair'),copy=document.getElementById('brCopy');
  var quiet=document.getElementById('brQuiet');
  if(quiet)quiet.onchange=function(e){
    if(!e.isTrusted||document.hidden||bootBusy||bootActing){paintBoot();return;}
    bootQuery(this.checked?'quiet':'auto');
  };
  if(ck)ck.onclick=function(){bootQuery('check');};
  if(pair)pair.onclick=function(e){if(e.isTrusted&&!bootPoll)bootSetting('pair');};
  if(copy)copy.onclick=function(e){
    if(!e.isTrusted||document.hidden)return;
    fetch('/api/bootcopy',{method:'POST'}).then(function(r){return r.json();}).then(function(r){
      toast(r.ok?policyText('已复制脱敏摘要','Summary copied'):T('connFail'));
    }).catch(function(){toast(T('connFail'));});
  };
}
document.addEventListener('visibilitychange',function(){
  if(document.hidden)return;
  var el=document.getElementById('tune');
  if(!bootPoll&&el&&el.classList.contains('show'))bootQuery('state');
});

function tunePost(k){
  return fetch('/api/tune', {method:'POST', headers:{'Content-Type':'application/json'},
                             body: JSON.stringify({k: k || ''})}).then(function(r){ return r.json(); });
}

function trowSwitch(key, title, sub, on){
  return '<div class="trow"><div style="flex:1"><div class="tl">' + title + '</div>'
       + (sub ? '<div class="ts">' + sub + '</div>' : '') + '</div>'
       + '<label class="switch"><input type="checkbox" data-tune="' + key + '"'
       + (on ? ' checked' : '') + '><span class="slider"></span></label></div>';
}

function trowValue(title, sub, value){
  return '<div class="trow disabled"><div style="flex:1"><div class="tl">' + title + '</div>'
       + (sub ? '<div class="ts">' + sub + '</div>' : '') + '</div>'
       + '<span class="tv">' + (value || '—') + '</span></div>';
}

function renderTune(){
  var d = tuneData || {};
  var r = d.root || {};
  var h = '';
  if(HAS_BRIDGE)h+='<div id="bootPanel">'+bootPanel(d.recovery)+'</div>';
  if(!HAS_BRIDGE||d.modeDirect===true||d.compat===true){
    h += trowSwitch('perf',T('tunePerf'),T('tunePerfSub'),d.perf);
    h += '<div class="info-note" style="border-top:0;margin:2px 0 0;padding:0 0 12px;border-bottom:0.5px solid var(--line)">'+T('perfNote')+'</div>';
    if(!d.compat){
      h += trowSwitch('save', T('tuneSave'), T('tuneSaveSub'), d.save);
      h += trowSwitch('balanced', T('tuneBal'), T('tuneBalSub'), d.balanced);
    }
  }
  var pinSec = parseInt(d.shortcut_keep_sec, 10);
  if (!pinSec || pinSec < 1) pinSec = 30;
  h += trowSwitch('shortcut_screen_on_keep', T('tunePinScreenKeep'),
                  T2('tunePinScreenKeepSub', {s: pinSec}), !!d.shortcut_screen_on_keep);
  var socOn = !!d.screen_off_clean;
  var socMin = parseInt(d.screen_off_clean_min, 10);
  if (!socMin || socMin < 1 || socMin > 180) socMin = 5;
  var socPresets = [1, 5, 10, 30];
  var socBtns = '';
  for (var si = 0; si < socPresets.length; si++) {
    var pm = socPresets[si];
    socBtns += '<button type="button" class="seg' + (socMin === pm ? ' on' : '') + '" '
             + 'data-clean-min="' + pm + '" '
             + 'style="flex:none;min-height:26px;height:26px;padding:0 8px;font-size:12px">'
             + T2('tuneCleanPreset', {m: pm}) + '</button>';
  }
  h += '<div class="trow" style="border-bottom:0;padding-bottom:8px"><div style="flex:1;min-width:0;padding-right:8px">'
     + '<div class="tl">' + T('tuneClean') + '</div>'
     + '<div class="ts">' + T('tuneCleanSub') + '</div></div>'
     + '<label class="switch"><input type="checkbox" data-tune="screen_off_clean"'
     + (socOn ? ' checked' : '') + '><span class="slider"></span></label></div>'
     + '<div class="trow" style="padding:0 0 12px;gap:6px;flex-wrap:wrap' + (socOn ? '' : ';opacity:.68') + '">'
     + '<span style="font-size:12px;color:var(--ink2);flex:none;white-space:nowrap">' + T('tuneCleanWait') + '</span>'
     + '<div style="display:flex;align-items:center;gap:5px;flex-wrap:wrap;flex:1;min-width:0">'
     +   socBtns
     +   '<span style="display:inline-flex;align-items:center;gap:4px;margin-left:auto">'
     +     '<input id="tuneCleanMinIn" type="number" inputmode="numeric" min="1" max="180" value="' + socMin + '" placeholder="5" '
     +     'style="width:50px;text-align:right;padding:4px 6px;font-size:12.5px;border:0.5px solid var(--line);border-radius:8px;background:var(--card);color:var(--ink);outline:none;-webkit-appearance:none">'
     +     '<span style="font-size:12px;color:var(--ink3);white-space:nowrap">' + T('tuneCleanUnit') + '</span>'
     +   '</span>'
     + '</div></div>';
  h += trowSwitch('gpu', T('tuneGpu'), T('tuneGpuSub'), d.gpu);
  h += trowSwitch('game', T('tuneGame'), T('tuneGameSub'), d.game);
  if (d.freezer_supported !== false) {
    h += trowSwitch('freezer', T('tuneFreezer'), T('tuneFreezerSub'), !!d.freezer);
  }
  h += '<div class="trow"><div style="flex:1"><div class="tl">' + T('milletTitle') + '</div>'
     + '<div class="ts">' + T2('milletSub', {n: (d.millet_count || 0)}) + '</div></div>'
     + '<button class="edit" id="milletOpen">' + T('edit') + '</button></div>';
  h += '<div class="tsect">' + T('rootNote') + '</div>';
  h += trowValue(T('rtName'), 'persist.sys.enable_rtmode', r.rtmode);
  h += trowValue(T('tempLimit'), 'rt_templimit_bottom ~ ceiling', r.templimit);
  h += trowValue(T('bootMode'), 'persist.sys.power.default.powermode', r.powermode);
  h += trowValue(T('governor'), 'scaling_governor', r.governor);
  document.getElementById('tuneBody').innerHTML = h;
  var mo = document.getElementById('milletOpen');
  if (mo) mo.onclick = openMillet;
  var cmIn = document.getElementById('tuneCleanMinIn');
  if (cmIn) {
    cmIn.onkeydown = function(ev){ if (ev.key === 'Enter') cmIn.blur(); };
    cmIn.onblur = function(){
      var raw = (cmIn.value || '').trim();
      var cur = parseInt((tuneData && tuneData.screen_off_clean_min) || 5, 10);
      if (!cur || cur < 1 || cur > 180) cur = 5;
      if (raw === '') {
        saveCleanMin(5, true);
        return;
      }
      var n = parseInt(raw, 10);
      if (!/^\d+$/.test(raw) || isNaN(n) || n < 1 || n > 180) {
        cmIn.value = String(cur);
        toast(T('tuneCleanMinBad'));
        return;
      }
      if (n === cur) return;
      saveCleanMin(n, false);
    };
  }
  if(HAS_BRIDGE)wireBoot(d);
  bindReboot(d);
}
function bindReboot(d){
  var rb = document.getElementById('tuneRebootBtn');
  if (rb) rb.onclick = function(){
    if (d.boot_recover_connected === false){
      toast(T('rebootNoAdb'));
      return;
    }
    var msg = (d.boot_recover !== false && d.boot_recover_ready) ? T('rebootAsk') : T('rebootAskUnready');
    askConfirm(msg, function(){
      toast(T('rebooting'));
      fetch('/api/rebootdev', {method:'POST'})
        .then(function(r){ return r.json(); })
        .then(function(res){
          if (!res || !res.ok) toast(T('rebootFail'));
        })
        .catch(function(){ toast(T('rebootFail')); });
    });
  };
}

function openTune(){
  bootExpanded=false;
  bootResult='';
  if(tuneData&&HAS_BRIDGE)paintBoot();
  document.getElementById('tune').classList.add('show');
  // 面板立刻弹出；数据没到之前先给个占位，别让用户以为点空了
  if (!tuneData){
    var tb = document.getElementById('tuneBody');
    if (tb) tb.innerHTML = '<div class="panel-loading">' + T('loading') + '</div>';
  }
  var epoch=bootEpoch,powerGuard=uiGuard;bootResult="";
  tunePost('').then(function(d){
    if(!d||!d.recovery&&HAS_BRIDGE){toast(T('connFail'));return;}
    if(tuneData&&epoch!==bootEpoch)d.recovery=tuneData.recovery;
    if(powerGuard!==uiGuard||perfBusy){
      var current=tuneData||{modeDirect:perfDirect,perf:perfCurrent};
      ['modeDirect','modeRom','perf','balanced','save','compat','boostOn','boostReason'].forEach(function(k){d[k]=current[k];});
    }else showPower(d);
    tuneData=d; renderTune();
  }).catch(function(){toast(T('connFail'));});
}

/* 用事件委托绑定，避免元素尚未就绪时绑定失效 */
document.addEventListener('click', function(e){
  if (e.target && e.target.closest && e.target.closest('#btnTune')) openTune();
});
console.log('tune-ready');
/* 初始化应用查找功能：全量遍历桌面建索引，可中断可续传 */
var idxRunning = false;

/* 无障碍未开启时的授权引导：有 ADB 时可一键「用 ADB 授权无障碍」，同时提供「打开应用信息（允许受限设置）」直达入口。 */
function askA11yChoice(canClassic, onClassic, canAdbGrant, onGranted, probeUnknown){
  var m = document.getElementById('modal');
  var keepChk = document.getElementById('a11yKeepChk');
  var manualMode = keepChk && !keepChk.checked;
  var hasAdb = !!canAdbGrant;
  document.getElementById('modal-msg').innerHTML =
      '<div class="info-title">' + (hasAdb ? T(manualMode ? 'idxA11yManualTitle' : 'idxA11yTitle') : ot('选择查找方式','Choose how to find apps')) + '</div>'
    + '<div class="info-note">' + T(!hasAdb ? 'idxDisconnected' : manualMode ? 'idxA11yManualBody' : 'idxA11yBody') + '</div>'
    + '<div class="info-note">' + T('a11yRestrictedTip') + '</div>'
    + ((hasAdb && onClassic && !canClassic) ? '<div class="info-note" style="color:var(--red)">'
                      + T(probeUnknown?'idxProbeFailed':'idxClassicOff') + '</div>' : '')
    + '<div class="banner-actions" style="margin-top:12px">'
    +   (hasAdb ? '<button class="banner-act primary" id="modal-a11y-adb">' + T('a11yGrantAdb') + '</button>' : '')
    +   '<button class="banner-act pc" id="modal-a11y-info">' + T('a11yOpenAppInfo') + '</button>'
    + '</div>';
  document.getElementById('modal-opt').style.display = 'none';
  var cancel = document.getElementById('modal-cancel');
  var ok = document.getElementById('modal-ok');
  ok.textContent = T('idxOpenA11y');
  if (canClassic && onClassic){
    cancel.style.display = '';
    cancel.textContent = T('idxClassic');
  } else {
    cancel.style.display = '';
    cancel.textContent = T('cancel');
  }
  m.classList.add('show');
  var adbBtn = document.getElementById('modal-a11y-adb');
  if (adbBtn) adbBtn.onclick = function(){
    if (adbBtn.disabled) return;
    adbBtn.disabled = true;
    adbBtn.textContent = T('a11yGranting');
    fetch('/api/a11ygrant', {method:'POST'})
      .then(function(r){ return r.json(); })
      .then(function(d){
        adbBtn.disabled = false;
        adbBtn.textContent = T('a11yGrantAdb');
        if (d && d.ready){
          m.classList.remove('show');
          toast(T('a11yGrantOk'), 3000);
          if (onGranted) setTimeout(onGranted, 250);
        } else {
          toast(T('a11yGrantFail'), 7000);
        }
      })
      .catch(function(){
        adbBtn.disabled = false;
        adbBtn.textContent = T('a11yGrantAdb');
        toast(T('a11yGrantFail'), 7000);
      });
  };
  var infoBtn = document.getElementById('modal-a11y-info');
  if (infoBtn) infoBtn.onclick = function(){
    fetch('/api/appinfo', {method:'POST'});
  };
  ok.onclick = function(){
    m.classList.remove('show');
    fetch('/api/a11ysettings', {method:'POST'});
  };
  cancel.onclick = function(){
    m.classList.remove('show');
    if (canClassic && onClassic) onClassic();
  };
}

/* 索引失败的前端异常也回传 Java，保证标准诊断日志里能查到。 */
function idxClientLog(event, detail){
  try {
    var msg = 'index_build ' + event;
    if (detail !== undefined && detail !== null) msg += ' ' + String(detail);
    if (msg.length > 320) msg = msg.slice(0, 320);
    fetch('/api/jslog', {method:'POST', headers:{'Content-Type':'application/json'},
                         body: JSON.stringify({msg: msg})}).catch(function(){});
  } catch (e) { }
}

/* classic=true 表示用户已经明确选了「经典查找」，后端不再弹无障碍提示 */
function runBuild(classic){
  if (idxRunning) return;
  idxRunning = true;
  var btn = document.getElementById('idxBtn');
  btn.disabled = true;
  btn.textContent = T('idxRunning');
  fetch('/api/buildindex', {method:'POST', headers:{'Content-Type':'application/json'},
                            body: JSON.stringify({classic: classic ? 1 : 0})})
    .then(function(r){ return r.json(); })
    .then(function(d){
      idxRunning = false;
      btn.disabled = false;
      btn.textContent = T('idxStart');
      if (d && d.bridgeError){
        idxClientLog('bridge_error', d.bridgeError);
        toast(T2('idxBridgeErr', {m: d.bridgeError}), 6000);
        return;
      }
      if (d && d.needA11y){
        var allowed = d.adbOk===true && d.canClassic===true;
        idxClientLog('need_a11y', 'canClassic=' + allowed + ' adbOk=' + !!d.adbOk);
        askA11yChoice(allowed, function(){ runBuild(true); }, !!d.adbOk, function(){ runBuild(false); }, d.probeUnknown);
        return;
      }
      if (d && d.needInject){
        idxClientLog('need_inject', 'classic injection denied');
        hintInjectBlocked();
        return;
      }
      if(d && !d.ok && d.reason==='channel'){
        idxClientLog('channel_lost','');
        askA11yChoice(false,null,false,null);
        return;
      }
      if(d && !d.ok && (d.reason==='navigation'||d.reason==='folders')){
        idxClientLog('interrupted',d.reason);
        toast(d.reason==='folders'?policyText('文件夹未能打开，索引未完成，请稍后重试','Folder unavailable. Index incomplete. Please retry.'):policyText('未能确认桌面翻页，请回到主屏幕后重试','Could not confirm the page change. Return to Home and retry.'),4500);
        return;
      }
      if(d && !d.ok && (d.unsupported||d.reason==='empty'||d.reason==='unreadable')){
        idxClientLog('unreadable',d.reason||'');
        toast(T('idxReadFailed'),5500);
        return;
      }
      if (!d || !d.ok){
        idxClientLog('request_failed', JSON.stringify(d || {}));
        toast(T('idxFail'));
        return;
      }
      if (d.paused) idxClientLog('paused', d.reason || '');
      if (d.done && !markIdxDone(Number(d.idx_at),Number(d.count))){
        toast(T('idxReadFailed'),5500);return;
      }
      toast(d.done ? T2('idxDone', {n: d.count}) : T('idxPaused'));
    })
    .catch(function(e){
      idxClientLog('fetch_error', e && e.message ? e.message : e);
      idxRunning = false;
      btn.disabled = false;
      btn.textContent = T('idxStart');
      toast(T('idxFail'));
    });
}

document.getElementById('idxBtn').onclick = function(){ runBuild(false); };

document.getElementById('alertClose').onclick = function(){
  document.getElementById('alert').classList.remove('show');
};
document.getElementById('tuneClose').onclick = function(){
  document.getElementById('tune').classList.remove('show');
};

function saveCleanMin(mins, isReset){
  tunePost('screen_off_clean_min=' + mins).then(function(d){
    tuneData = d;
    renderTune();
    var m = (d && d.screen_off_clean_min) || mins;
    toast(isReset ? T('tuneCleanMinReset') : T2('tuneCleanMinSaved', {m: m}));
  }).catch(function(){});
}

document.getElementById('tuneBody').addEventListener('click', function(e){
  var b = e.target && e.target.closest ? e.target.closest('[data-clean-min]') : null;
  if (!b) return;
  var m = parseInt(b.getAttribute('data-clean-min'), 10);
  if (!m || m < 1 || m > 180) return;
  saveCleanMin(m, false);
});

document.getElementById('tuneBody').addEventListener('change', function(e){
  var cb = e.target.closest('[data-tune]');
  if (!cb) return;
  var key = cb.getAttribute('data-tune');
  if(key==='boot_recover'){bootQuery(cb.checked?'on':'off');return;}
  if(key==='perf'||key==='save'||key==='balanced'){setPower(key,cb,true);return;}
  cb.disabled = true;
  tunePost(key + '=' + (cb.checked ? '1' : '0')).then(function(d){
    tuneData = d;
    renderTune();
    if (key === 'shortcut_screen_on_keep'){
      var ps = (d && d.shortcut_keep_sec) || 30;
      toast(cb.checked ? T2('tunePinScreenKeepOn', {s: ps}) : T('tunePinScreenKeepOff'));
    } else if (key === 'screen_off_clean'){
      var cm = (d && d.screen_off_clean_min) || 5;
      toast(cb.checked ? T2('tuneCleanOn', {m: cm}) : T('tuneCleanOff'));
    } else if (key === 'freezer'){
      toast(T('tuneFreezerSaved'));
    }
  });
});

/* ---------- Millet 白名单编辑 ---------- */
var milletSet = new Set();     // 本次勾选的（待保存）
var milletSaved = new Set();   // 服务端当前白名单，只用于展示胶囊，不再预勾选
var milletSortMode = 'default';

function openMillet(){
  // 🔴 先开面板再拉数据。
  // 桥的 worker 是单线程，刷新列表时 /api/list 会独占它几秒 ——
  // 原来这里等 fetch 回来才 show，那几秒里点「白名单」完全没反应，像是卡死。
  // 现在立刻用上一次的数据画出面板，拿到新数据再重绘。
  document.getElementById('mq').value = '';
  milletSet = new Set();
  document.getElementById('millet').classList.add('show');
  renderMillet();
  ensureIdle(renderMillet);

  fetch('/api/millet', {method:'POST', headers:{'Content-Type':'application/json'},
                        body: JSON.stringify({})})
    .then(function(r){ return r.json(); })
    .then(function(d){
      if (!d) return;
      milletSaved = new Set((d.list || '').split(',')
        .map(function(s){ return s.trim(); }).filter(function(s){ return s.length; }));
      // 不再预勾选：白名单状态由行内的「白名单」胶囊表达，勾选框只表示「本次要加入」
      renderMillet();
      ensureIdle(renderMillet);
    })
    .catch(function(){});
}

function renderMillet(){
  var q = (document.getElementById('mq').value || '').trim().toLowerCase();
  var onlyPicked = (milletSortMode === 'picked');
  var arr = apps.filter(function(a){
    if (onlyPicked && !milletSet.has(a.pkg)) return false;
    return !q || a.pkg.toLowerCase().indexOf(q) >= 0 || a.label.toLowerCase().indexOf(q) >= 0;
  });
  if (!onlyPicked){
    applySort(arr, milletSortMode);
    // 这个页面默认把白名单应用排在最前，一眼就能看出谁已经在名单里
    if (milletSortMode === 'default') whiteFirst(arr);
  }
  var html = '';
  for (var i = 0; i < arr.length; i++){
    var a = arr[i];
    var on = milletSet.has(a.pkg);
    var saved = milletSaved.has(a.pkg);
    var cls = 'li' + (a.frozen ? ' frozen' : (a.restricted ? ' restricted' : ''))
            + (on ? ' on' : '');
    html += '<li class="' + cls + '" data-mpkg="' + a.pkg + '">'
         +  '<span class="chk">' + (on ? '✓' : '') + '</span>'
         +  '<div class="meta"><div class="name"><span class="nm">' + a.label + '</span>'
         +    sysTag(a) + '</div>'
         +  '<div class="pkg">' + a.pkg + '</div>' + subline(a, milletSortMode) + '</div>'
         +  '<div class="rt">'
         +    (saved ? '<span class="tag b">' + T('tagWhite') + '</span>' : '')
         +    stateTag(a) + '</div></li>';
  }
  if (!html) html = '<div class="empty">' + T('empty') + '</div>';
  document.getElementById('milletList').innerHTML = html;
  updateMilletInfo();
}

function updateMilletInfo(){
  var el = document.getElementById('milletSel');
  if (el) el.innerHTML = T2('infoSel', {n: milletSet.size, t: apps.length})
        + (milletSaved.size ? ' · ' + T2('milletNow', {n: milletSaved.size}) : '');
  var c = document.getElementById('milletClear');
  if (c) c.disabled = (milletSet.size === 0);
  // 已勾选应用占用的内存合计，贴在最右侧
  var m = document.getElementById('milletMem');
  if (!m) return;
  var sum = 0;
  for (var i = 0; i < apps.length; i++)
    if (milletSet.has(apps[i].pkg)) sum += (apps[i].pss || 0);
  if (sum > 0 && memTotal) {
    m.innerHTML = T2('memSel', {
      u: (sum / 1048576).toFixed(2),
      p: (sum * 100.0 / memTotal).toFixed(1)
    });
  } else {
    m.textContent = '';
  }
}

document.getElementById('mq').addEventListener('input', renderMillet);

/* 标题旁的 ⓘ：点一下展开说明，再点收起 */
document.getElementById('milletInfo').addEventListener('click', function(){
  var n = document.getElementById('milletNote');
  n.style.display = (n.style.display === 'none' || !n.style.display) ? 'block' : 'none';
});

document.getElementById('milletClose').onclick = function(){
  document.getElementById('millet').classList.remove('show');
};

document.getElementById('milletClear').onclick = function(){
  if (!milletSet.size) return;
  milletSet.clear();
  renderMillet();
};

document.getElementById('milletList').addEventListener('click', function(e){
  var li = e.target.closest('li');
  if (!li) return;
  var p = li.getAttribute('data-mpkg');
  if (milletSet.has(p)) milletSet.delete(p); else milletSet.add(p);
  renderMillet();
});

document.getElementById('milletSort').addEventListener('click', function(e){
  var b = e.target.closest('[data-msort]');
  if (!b) return;
  milletSortMode = b.getAttribute('data-msort');
  document.querySelectorAll('#milletSort .seg').forEach(function(x){ x.classList.remove('on'); });
  b.classList.add('on');
  if (milletSortMode === 'idle' && !idleMap){
    ensureIdle(renderMillet);
    return;
  }
  renderMillet();
});

document.getElementById('milletSave').onclick = function(){
  var csv = Array.from(milletSet).join(',');
  function doSave(){
    fetch('/api/millet', {method:'POST', headers:{'Content-Type':'application/json'},
                          body: JSON.stringify({csv: csv})})
      .then(function(r){ return r.json(); })
      .then(function(){
        toast(T2('tSaved', {n: milletSet.size}));
        document.getElementById('millet').classList.remove('show');
        if (tuneData) tuneData.millet_count = milletSet.size;
        load(true);   // 主列表要重刷，否则「白名单」胶囊不会更新
      });
  }
  // 保存是整体覆盖：勾得比原来少就会删条目，先确认一次，别静默丢配置
  if (milletSaved.size > milletSet.size){
    askConfirm(T2('cfmMillet', {a: milletSaved.size, b: milletSet.size}), doSave);
    return;
  }
  doSave();
};

/* ---------- 设置页：名称 / 主题 ---------- */
document.getElementById('appTitle').addEventListener('click', openSettings);

document.getElementById('setClose').onclick = closeSettings;

/* 设置页右上角的按钮：规则 / 授权 / 操作历史 */
document.getElementById('setRules').onclick = openRules;
document.getElementById('rulesClose').onclick = closeRules;
document.getElementById('setHistory').onclick = openHistory;
document.getElementById('setRelay').onclick = openRelay;
document.getElementById('relayClose').onclick = closeRelay;
document.getElementById('apkPickBtn').onclick = pickLocalApk;
document.getElementById('hisClose').onclick = closeHistory;
document.getElementById('bkSaveBtn').onclick = doBackupSave;
document.getElementById('bkShareBtn').onclick = doBackupShare;
document.getElementById('bkImportBtn').onclick = doBackupPickImport;
document.getElementById('bkDirBtn').onclick = doBackupChangeDir;
document.getElementById('bkDirReset').onclick = doBackupResetDir;
document.getElementById('hisClear').onclick = function(){
  askConfirm(T('hisClearAsk'), function(){
    fetch('/api/historyclear', {method:'POST'})
      .then(function(r){ return r.json(); })
      .then(function(){ loadHistory(); })
      .catch(function(){});
  });
};
/* 改条数：失焦或回车时提交。
   规则：纯数字才接受；超过 10000 截断成 10000；
   出现任何非数字（含正负号、字母、空）一律回落到默认值 200。 */
document.getElementById('hisLimit').addEventListener('change', function(){
  var raw = String(this.value == null ? '' : this.value).trim();
  var v;
  if (!/^\d+$/.test(raw)){
    v = 200;                       // 非纯数字 → 默认值（0 是纯数字，允许）
  } else {
    v = parseInt(raw, 10);
    if (v > 10000) v = 10000;      // 超上限截断
  }
  this.value = v;
  fetch('/api/historylimit', {
    method:'POST',
    headers: {'Content-Type':'application/json'},
    body: JSON.stringify({limit: v})
  }).then(function(r){ return r.json(); })
    .then(function(){ loadHistory(); })
    .catch(function(){});
});

document.getElementById('nameBar').addEventListener('click', function(e){
  var b = e.target.closest('[data-name]');
  if (!b) return;
  var v = b.getAttribute('data-name');
  if (v === appName) return;
  appName = v;
  localStorage.setItem('appName', v);
  applyName();
  renderSettings();
  fetch('/api/name', {method:'POST', headers:{'Content-Type':'application/json'},
                      body: JSON.stringify({name: v})})
    .then(function(r){ return r.json(); })
    .then(function(d){
      toast(d && d.ok ? T('tNameOk') : T('tNameFail'));
    })
    .catch(function(){ toast(T('tNameFail')); });
});

document.getElementById('themeBar').addEventListener('click', function(e){
  var b = e.target.closest('[data-theme]');
  if (!b) return;
  themeMode = b.getAttribute('data-theme');
  localStorage.setItem('theme', themeMode);
  applyTheme();
  renderSettings();
});

/* 启动风险提示：只能通过「同意并使用」关闭，点遮罩无效 */
document.getElementById('riskOk').addEventListener('click', function(){
  // 记「已同意」而不是「这个版本已同意」：覆盖安装保留、卸载重装清空，
  // 正好对应「只有全新安装才需要再看一次」。
  // 同时写后端：WebView 的 localStorage 会被系统清掉，SharedPreferences 才是权威。
  localStorage.setItem('riskOk', '1');
  fetch('/api/riskagree', {method:'POST'}).catch(function(){});
  document.getElementById('risk').classList.remove('show');
});
document.getElementById('riskQuit').addEventListener('click', function(){
  // 有 Java 桥就真的退出；Termux 版没有桥，退回关闭窗口
  if (window.Bridge && window.Bridge.exitApp) { window.Bridge.exitApp(); return; }
  window.close();
});

document.getElementById('tipChk').addEventListener('change', function(){
  showTip = this.checked;
  localStorage.setItem('showTip', showTip ? '1' : '0');
  applyTip();
  renderSettings();
});

/* ---------- 保活 ----------
   启动时静默做两件事：把自己加进电源管理白名单（界面不展示这条）、
   按上次保存的选择决定是否隐藏最近任务卡片。默认隐藏。 */
var keepHide = true, keepInited = false;

function renderKeep(){
  var c = document.getElementById('showCardChk');
  if (c) c.checked = !keepHide;          // 开关语义是「显示卡片」，与 hide 相反
}

function keepAliveInit(){
  loadNotice();
  fetch('/api/keepalive', {method:'POST'})
    .then(function(r){ return r.json(); })
    .then(function(d){
      if (!d || !d.ok) return;
      keepHide = !!d.hide_recents; renderKeep();
      // 刚更新完 → 自动打开设置页（标记由 Java 侧读取后即清除）
      if (d.open_settings) setTimeout(function(){ openSettings(); }, 400);
    })
    .catch(function(){});
}

/* 设置页公告：仓库 docs/NOTICE.md（中文）/ NOTICE.en.md（英文）。
   24 小时内由后端缓存；拉不到或内容为空时保持默认文案（反馈 QQ 群）。 */
function loadNotice(){
  fetch('/api/notice', {method:'POST'})
    .then(function(r){ return r.json(); })
    .then(function(d){
      if (!d || !d.ok || !d.text) return;
      var el = document.getElementById('noticeText');
      if (el){ el.textContent = d.text; el.setAttribute('data-notice', '1'); }
    })
    .catch(function(){});
}

(function(){
  var c = document.getElementById('showCardChk');
  if (!c) return;
  c.addEventListener('change', function(){
    var hide = !c.checked;
    fetch('/api/hiderecents', {method:'POST', headers:{'Content-Type':'application/json'},
                               body: JSON.stringify({on: hide})})
      .then(function(r){ return r.json(); })
      .then(function(d){
        if (!d || !d.ok){ toast(T('keepFail')); c.checked = !c.checked; return; }
        keepHide = hide; renderKeep();
        toast(hide ? T('keepHidden') : T('keepShown'));
      })
      .catch(function(){ toast(T('tFail')); c.checked = !c.checked; });
  });
})();

/* AOT 编译保持：夜间 02:00-05:00 + 充电满电 + 息屏时，自动补编因更新失效的应用 */
(function(){
  var c = document.getElementById('aotChk');
  if (!c) return;
  function renderAot(d){
    if (!d || !d.ok) return;
    c.checked = !!d.on;
    var el = document.getElementById('aotState');
    if (el) {
      if (d.on && d.pending > 0) { el.textContent = '(' + T('aotPending') + d.pending + ')'; el.style.display = ''; }
      else if (d.on && d.done > 0) { el.textContent = '(' + T('aotDone') + d.done + ')'; el.style.display = ''; }
      else { el.textContent = ''; el.style.display = 'none'; }
    }
  }
  fetch('/api/aotstate', {method:'POST'})
    .then(function(r){ return r.json(); })
    .then(renderAot)
    .catch(function(){});
  c.addEventListener('change', function(){
    var on = c.checked;
    fetch('/api/aotkeep', {method:'POST', headers:{'Content-Type':'application/json'},
                           body: JSON.stringify({on: on})})
      .then(function(r){ return r.json(); })
      .then(function(d){
        if (!d || !d.ok){ toast(T('keepFail')); c.checked = !c.checked; return; }
        toast(on ? T('aotOn') : T('aotOff'));
        fetch('/api/aotstate', {method:'POST'})
          .then(function(r){ return r.json(); }).then(renderAot).catch(function(){});
      })
      .catch(function(){ toast(T('tFail')); c.checked = !c.checked; });
  });
})();

/* 「保持无障碍」开关（默认打开）：关闭后不自动写入无障碍设置，需要时每次提醒手动授权 */
(function(){
  var c = document.getElementById('a11yKeepChk');
  if (!c) return;
  fetch('/api/a11ystate', {method:'POST'})
    .then(function(r){ return r.json(); })
    .then(function(d){
      if (d && d.ok && typeof d.keep === 'boolean') c.checked = d.keep;
    })
    .catch(function(){});
  c.addEventListener('change', function(){
    var on = c.checked;
    fetch('/api/a11ykeep', {method:'POST', headers:{'Content-Type':'application/json'},
                            body: JSON.stringify({on: on})})
      .then(function(r){ return r.json(); })
      .then(function(d){
        if (!d || !d.ok){ toast(T('keepFail')); c.checked = !c.checked; return; }
        toast(on ? T('a11yKeepOn') : T('a11yKeepOff'));
      })
      .catch(function(){ toast(T('tFail')); c.checked = !c.checked; });
  });
})();

/* 「界面提示」这个词本身看不出指什么，点 ⓘ 给一句解释 */
(function(){
  var i = document.getElementById('tipHelp');
  if (!i) return;
  i.addEventListener('click', function(e){ e.stopPropagation(); toast(T('tipHelp')); });
})();

/* 打开系统电池设置：读不到设计容量时，让用户自己去系统里看健康度 */
/* 文案里的内联链接（查看 / 通知 / 自启动）都用事件委托 —— applyLang 重绘会重建节点 */
document.addEventListener('click', function(e){
  if (!e.target) return;
  var id = e.target.id;
  if (id !== 'lnkNotif' && id !== 'lnkAuto' && id !== 'lnkPower') return;
  e.preventDefault();
  var k = id === 'lnkNotif' ? 'notif' : (id === 'lnkAuto' ? 'autostart' : 'power');
  fetch('/api/opensetting', {method:'POST', headers:{'Content-Type':'application/json'},
                             body: JSON.stringify({k: k})})
    .catch(function(){});
});

/* 「查看」是内联在文案里的链接，applyLang 重绘会重建节点 —— 用事件委托才绑得住 */
document.addEventListener('click', function(e){
  if (!e.target || e.target.id !== 'lnkBattSet') return;
  e.preventDefault();
  fetch('/api/battsettings', {method:'POST'}).catch(function(){});
});

/* 电池设计容量：留空 = 回到自动探测；填了就以填的为准 */
(function(){
  var din = document.getElementById('battDesignIn');
  if (!din) return;
  din.addEventListener('change', function(){
    var raw = din.value.trim();
    var v = raw === '' ? 0 : parseInt(raw, 10);
    // 必须整串都是数字：parseInt('1000d') 会静默得到 1000，把脏输入当合法值
    if (raw !== '' && (!/^[0-9]+$/.test(raw) || isNaN(v) || v < 1000 || v > 30000)){
      toast(T('battDesignBad'));
      din.value = '';
      return;
    }
    fetch('/api/design', {method:'POST', headers:{'Content-Type':'application/json'},
                          body: JSON.stringify({mah: v})})
      .then(function(r){ return r.json(); })
      .then(function(d){
        if (!d || !d.ok){ toast(T('tFail')); return; }
        if (lastBattery && v > 0){
          lastBattery.design_mah = v;
          lastBattery.design_src = 'user';
        }
        // 立刻使 listCache 过期并同步 battery 缓存：避免用户在 load(true) 返回前关掉 App，
        // 60 秒内重开时 restoreCache(1) 拿旧缓存盖回旧容量。
        try {
          var rawC = localStorage.getItem(CACHE_KEY);
          if (rawC){
            var c = JSON.parse(rawC);
            if (c){
              c.t = 1; // 非零以保留首屏列表渲染，但必定过期，下次打开必向 Java 重拉电池健康度
              if (c.battery && v > 0){
                c.battery.design_mah = v;
                c.battery.design_src = 'user';
              }
              localStorage.setItem(CACHE_KEY, JSON.stringify(c));
            }
          }
        } catch (e) {}
        toast(v ? T2('battDesignSaved', {n: v}) : T('battDesignCleared'));
        if (loadBusy) loadQueued = true;
        else load(true);          // 重拉列表，健康度按新容量立刻重算
      })
      .catch(function(){ toast(T('tFail')); });
  });
})();

/* 建标保活时间：退出前台后等待多少秒自动归档（默认 30s，范围 1–21600s / 6h） */
(function(){
  var sin = document.getElementById('shortcutKeepIn');
  if (!sin) return;
  var curSec = 30;
  fetch('/api/shortcutkeep', {method:'POST'})
    .then(function(r){ return r.json(); })
    .then(function(d){
      if (d && d.ok && d.sec > 0){ curSec = d.sec; sin.value = String(d.sec); }
    })
    .catch(function(){});
  sin.addEventListener('change', function(){
    var raw = sin.value.trim();
    var v = raw === '' ? 0 : parseInt(raw, 10);
    if (raw !== '' && (!/^[0-9]+$/.test(raw) || isNaN(v) || v < 1 || v > 21600)){
      toast(T('shortcutKeepBad'));
      sin.value = String(curSec);
      return;
    }
    fetch('/api/shortcutkeep', {method:'POST', headers:{'Content-Type':'application/json'},
                                body: JSON.stringify({sec: v})})
      .then(function(r){ return r.json(); })
      .then(function(d){
        if (!d || !d.ok){ toast(T('tFail')); sin.value = String(curSec); return; }
        curSec = d.sec || 30;
        sin.value = String(curSec);
        toast(v === 0 ? T('shortcutKeepReset') : T2('shortcutKeepSaved', {n: curSec}));
      })
      .catch(function(){ toast(T('tFail')); sin.value = String(curSec); });
  });
})();

/* ---------- 检查更新 ----------
   默认不联网：只有用户点「检查」或开了自动检查且距上次超过 24 小时，才会发一次 GET。
   请求只带 GitHub 公开 API 的常规头，不上传任何本机信息。 */
var UPD_AUTO = 'updAuto', UPD_LAST = 'updLast';
var updUrl = '', updApk = '', updSha = '', updSiteApk = '', updSiteSha = '', updFallbackPage = '';

function cmpVer(a, b){
  a = String(a || '').replace(/^v/i, '').split('.');
  b = String(b || '').replace(/^v/i, '').split('.');
  for (var i = 0; i < 3; i++){
    var x = parseInt(a[i] || '0', 10) || 0, y = parseInt(b[i] || '0', 10) || 0;
    if (x !== y) return x > y ? 1 : -1;
  }
  return 0;
}

/* 启动时读一次版本号存起来：updState 的文案会被检查结果覆盖，不能每次去 DOM 里取 */
var CUR_VER = (function(){
  var el = document.querySelector('[data-ver]');
  return el ? (el.getAttribute('data-ver') || '') : '';
})();
function curVer(){ return CUR_VER; }

/* 外链一律交给系统浏览器：WebView 里直接跳转会把整个界面替换掉 */
function openExtUrl(url){
  var a = document.createElement('a');
  a.href = url; a.style.display = 'none';
  document.body.appendChild(a);
  a.click();
  setTimeout(function(){ if (a.parentNode) a.parentNode.removeChild(a); }, 0);
}

/* 记录状态而不是直接写死文案：切换语言时要能按新语言重绘 */
var updKind = 'current', updVar = '';
/* 标题栏直接显示版本号；检查结果只临时顶替 1 秒，随后自动回到版本号。
   用短文案（4~5 字）而不是「已是最新版本 2.1.0」，因为标签列只有 84px。 */
var updTimer = null;

function renderUpdState(){
  var el = document.getElementById('updLabel');
  if (!el) return;
  if (updTimer){ clearTimeout(updTimer); updTimer = null; }
  // 进行中状态（检查中 / 将自动重启）必须常驻，直到被下一个状态替换 ——
  // 只有终态（已是最新 / 发现新版本 / 检查失败）才需要 2 秒后回落到版本号
  if (updKind === 'restarting'){ el.textContent = T('updRestart'); return; }
  if (updKind === 'checking'){ el.textContent = T('updCheckingShort'); return; }
  var k = {latest:'updLatestShort', new:'updNewShort', fail:'updFailShort'}[updKind];
  if (!k){ el.textContent = T2('updCurrent', {v: curVer()}); return; }
  el.textContent = updVar ? T2(k, {v: updVar}) : T(k);
  updTimer = setTimeout(function(){
    updKind = 'current';
    el.textContent = T2('updCurrent', {v: curVer()});
  }, 2000);
}
function setUpdState(kind, v){ updKind = kind; updVar = v || ''; renderUpdState(); }

function checkUpdate(silent){
  var btn = document.getElementById('updBtn');
  if (btn) btn.disabled = true;
  if (!silent) setUpdState('checking');
  fetch('/api/update', {method:'POST'})
    .then(function(r){ return r.json(); })
    .then(function(d){
      if (btn) btn.disabled = false;
      localStorage.setItem(UPD_LAST, String(Date.now()));
      if (!d || !d.ok){
        setUpdState('fail');
        if (!silent) toast(T('updFail'));
        return;
      }
      // 用后端清洗过的 ver：多通道版的 tag 是 multi-v3.9.0，
      // 直接拿 tag 比大小会 parseInt('multi-v3') = NaN → 永远判成「已是最新」
      var latest = String(d.ver || d.tag || '').replace(/^v/i, '');
      if (cmpVer(latest, curVer()) > 0){
        updUrl = d.url || '';
        updApk = d.apk || '';                 // 有资产地址就走应用内静默安装
        updSha = d.sha256 || '';
        updSiteApk = d.site_apk || '';
        updSiteSha = d.site_sha256 || '';
        updFallbackPage = d.fallback_page || 'https://www.mineapp.download/';
        setUpdState('new', latest);
        toast(T2('updNew', {v: latest}));
        var label = updApk ? 'updInstall' : 'updOpen';
        if (btn){ btn.textContent = T(label); btn.setAttribute('data-t', label); }
      } else {
        updUrl = ''; updApk = ''; updSha = '';
        updSiteApk = ''; updSiteSha = ''; updFallbackPage = '';
        setUpdState('latest', curVer());
        if (!silent) toast(T2('updLatest', {v: curVer()}));
        if (btn){ btn.textContent = T('updCheck'); btn.setAttribute('data-t', 'updCheck'); }
      }
    })
    .catch(function(){
      if (btn) btn.disabled = false;
      setUpdState('fail');
      if (!silent) toast(T('updFail'));
    });
}

/* 应用内静默安装：下载 → cp 到 /data/local/tmp → pm install -r，全程无系统安装器弹窗。
   失败（签名变了 / 系统拒绝）就退回浏览器下载，不让用户卡住。 */
var progTimer = null;

function stopProg(){
  if (progTimer){ clearInterval(progTimer); progTimer = null; }
}

/* 把「更新」按钮本身当进度条：背景按百分比填充，文字跟着变 */
function paintProg(pct, text){
  var btn = document.getElementById('updBtn');
  if (!btn) return;
  btn.classList.add('prog');
  btn.style.setProperty('--p', (pct || 0) + '%');
  if (text != null) btn.textContent = text;
}

function clearProg(){
  var btn = document.getElementById('updBtn');
  if (!btn) return;
  btn.classList.remove('prog');
  btn.style.removeProperty('--p');
}

/* 每 300ms 拉一次进度 */
function pollProg(){
  fetch('/api/installprogress', {method:'POST'})
    .then(function(r){ return r.json(); })
    .then(function(d){
      if (!d) return;
      if (d.phase === 'download'){
        paintProg(d.pct || 0, (d.pct || 0) + '%');
      } else if (d.phase === 'finishing'){
        paintProg(100, T('updFinishing'));   // 满格停留，随后才重启
      } else if (d.phase === 'install'){
        paintProg(100, T('updFinishing'));   // 不再用「更新中」：三个字会把按钮撑宽
      } else if (d.phase === 'done'){
        paintProg(100, T('updDone'));
      } else if (d.phase === 'fail'){
        clearProg();
        var b = document.getElementById('updBtn');
        if (b) b.textContent = T('updInstallFail');
      }
    })
    .catch(function(){});
}

function installUpdate(){
  var btn = document.getElementById('updBtn');
  if (btn) btn.disabled = true;
  setUpdState('restarting');          // 常驻：将自动重启
  paintProg(0, '0%');                 // 按钮自己当进度条
  pollProg();
  stopProg();
  progTimer = setInterval(pollProg, 300);
  fetch('/api/installupdate', {method:'POST', headers:{'Content-Type':'application/json'},
                               body: JSON.stringify({
                                 url: updApk,
                                 sha256: updSha,
                                 site_url: updSiteApk,
                                 site_sha256: updSiteSha
                               })})
    .then(function(r){ return r.json(); })
    .then(function(d){
      pollProg();
      if (d && d.ok){
        // msg=installed：包装上了但没拉起前台（某些机型 am start 被挡）
        toast(d.msg === 'installed' ? T('updOpenIt') : T('updInstallDone'));
        return;
      }
      stopProg(); clearProg();
      // msg=restricted：系统安装器已经替我们弹出来了，别再把人送去浏览器
      if (d && d.msg === 'restricted'){ toast(T('updNeedAllow')); return; }
      fallbackDownload();
    })
    .catch(function(){ stopProg(); clearProg(); fallbackDownload(); });
}

function fallbackDownload(){
  var btn = document.getElementById('updBtn');
  if (btn){ btn.disabled = false; btn.textContent = T('updOpen'); }
  toast(T('updInstallFail'));
  if (updFallbackPage) openExtUrl(updFallbackPage);
  else if (updUrl) openExtUrl(updUrl);
}

/* 「授权 / 配对」是同一个按钮，按当前通道决定文案与动作（见 paintChanRow），
   不再在这里单独绑定 —— 以前写死 szBtn，改成无线 ADB 后该元素不存在会抛错，
   后面的初始化整段都不执行。 */

/* 从 Shizuku 授权页 / 系统设置返回时刷新一次状态（WebView 恢复可见即触发） */
document.addEventListener('visibilitychange', function(){
  if (!document.hidden && typeof renderChan === 'function') renderChan();
});

document.getElementById('updBtn').addEventListener('click', function(){
  if (updApk){ installUpdate(); return; }      // 有安装包 → 应用内装
  if (updUrl){ openExtUrl(updUrl); return; }   // 只有网页 → 去下载页
  checkUpdate(false);
});

var updChk = document.getElementById('updAutoChk');
if (updChk){
  updChk.checked = localStorage.getItem(UPD_AUTO) === '1';
  updChk.addEventListener('change', function(){
    localStorage.setItem(UPD_AUTO, updChk.checked ? '1' : '0');
    toast(updChk.checked ? T('updAutoOn') : T('updAutoOff'));
  });
}
setUpdState('current', curVer());

/* 版本号连击三下：导出本应用日志并调起系统原生文件分享面板（离线无需 ADB） */
(function(){
  var lb = document.getElementById('updLabel');
  if (!lb) return;
  var taps = 0, lastAt = 0, busyLog = false;
  lb.addEventListener('click', function(){
    if (busyLog) return;
    var now = Date.now();
    taps = (now - lastAt <= 900) ? (taps + 1) : 1;
    lastAt = now;
    if (taps < 3) return;
    taps = 0;
    busyLog = true;
    toast(T('logSharing'), 1800);
    fetch('/api/sharelog', {method:'POST', headers:{'Content-Type':'application/json'},
          body: JSON.stringify({lang: lang() === 'en' ? 'en' : 'zh'})})
      .then(function(r){ return r.json(); })
      .then(function(d){
        busyLog = false;
        if (!d || !d.ok){
          toast(T2('logShareFail', {m: (d && d.msg) || T('tUnknown')}), 3600);
        }
      })
      .catch(function(e){
        busyLog = false;
        toast(T2('logShareFail', {m: String(e)}), 3600);
      });
  });
})();

/* 自动检查：默认关闭。开着也要距上次超过 24 小时才发请求，启动时不打扰 */
setTimeout(function(){
  if (localStorage.getItem(UPD_AUTO) !== '1' || optBusy || (rulesTab==='opt' && document.getElementById('rules').classList.contains('show'))) return;
  var last = parseInt(localStorage.getItem(UPD_LAST) || '0', 10);
  if (Date.now() - last < 24 * 3600 * 1000) return;
  checkUpdate(true);
}, 6000);

document.getElementById('iconToggle').addEventListener('click', function(e){
  e.preventDefault();
  iconExpanded = !iconExpanded;
  renderIcons();
});

document.getElementById('iconGrid').addEventListener('click', function(e){
  var c = e.target.closest('[data-icon]');
  if (!c) return;
  var k = c.getAttribute('data-icon');
  if (k === iconKey) return;
  iconKey = k;
  localStorage.setItem('iconKey', k);
  renderIcons();
  fetch('/api/icon', {method:'POST', headers:{'Content-Type':'application/json'},
                      body: JSON.stringify({key: k})})
    .then(function(r){ return r.json(); })
    .then(function(d){ toast(d && d.ok ? T('tIconOk') : T('tIconFail')); })
    .catch(function(){ toast(T('tIconFail')); });
});

document.getElementById('langBar').addEventListener('click', function(e){
  var b = e.target.closest('[data-lang]');
  if (!b) return;
  var v = b.getAttribute('data-lang');
  if (v === langMode) return;
  langMode = v;
  localStorage.setItem('lang', v);
  relang();
});

/* 主界面「从左往右滑」进入设置，设置页「从右往左滑」退回主界面。
   注意两点：
   1. 只靠 touchend 不可靠 —— 短距离拖动会被 WebView 当成滚动手势并改发
      touchcancel，touchend 根本不触发。所以在 touchmove 里即时判定。
   2. 阈值是 CSS px（不是设备像素），屏宽约 360，45px ≈ 1/8 屏宽。 */
var _tx = 0, _ty = 0, _tsw = false;
document.addEventListener('touchstart', function(e){
  if (e.touches.length !== 1) { _tsw = false; return; }
  var tag = e.target && e.target.tagName;
  if (tag === 'INPUT' || tag === 'TEXTAREA') { _tsw = false; return; }  // 输入框里允许选择文字
  _tx = e.touches[0].clientX; _ty = e.touches[0].clientY; _tsw = true;
}, {passive:true});
document.addEventListener('touchcancel', function(){ _tsw = false; }, {passive:true});

function _maybeSwipe(x, y){
  if (_chkDrag && _chkDrag.active) return;
  var dx = x - _tx, dy = y - _ty;
  if (Math.abs(dx) < 45 || Math.abs(dy) > 70 || Math.abs(dx) < Math.abs(dy) * 1.4) return;
  _tsw = false;
  if (document.querySelector('#rules.show, #relay.show, #history.show, #alert.show, #tune.show, #millet.show')) return;
  var st = document.getElementById('settings');
  if (st && st.classList.contains('show')){
    if (dx < 0) closeSettings();          // 从右往左 → 退回主界面
    return;
  }
  if (document.querySelector('.sheet.show')) return;   // 其它弹层里不处理
  if (dx > 0) openSettings();             // 从左往右 → 进入设置
}
document.addEventListener('touchmove', function(e){
  if (!_tsw) return;
  var t = e.touches[0];
  _maybeSwipe(t.clientX, t.clientY);
}, {passive:true});
document.addEventListener('touchend', function(e){
  if (!_tsw) return;
  _tsw = false;
  var t = e.changedTouches[0];
  _maybeSwipe(t.clientX, t.clientY);
}, {passive:true});

applyName();
applyTheme();
applyTip();
applyLang();

/* 底部内存由原生侧主动推过来：KeepAliveService 每 3 秒查一次内存（通知栏本来就要查），
   查完直接调这个函数，不再让前端挂定时器轮询 —— 一条命令的结果两处共用。 */
window.__onMem = function(total, avail, pct){
  if (!total) return;
  memTotal = total;
  memAvail = avail || 0;
  memPct = pct || 0;
  updateMemOnly();
};

/* 电池实时功率同样由 KeepAliveService 顺手推送，主界面温度后的「3.2W」常显并随亮屏实时刷新 */
window.__onPower = function(watts, currentMa, voltageMv, charging, full, plugged, temp, factor){
  if (!lastBattery || !voltageMv) return;
  lastBattery.power_factor = factor || 1;
  lastBattery.watts = watts;
  lastBattery.current_ma = currentMa;
  lastBattery.voltage_mv = voltageMv;
  lastBattery.charging = !!charging;
  lastBattery.full = !!full;
  lastBattery.plugged = plugged || 0;
  if (temp > 0) lastBattery.temp = temp;
  updateBattery(lastBattery);
};

/* Termux 版没有 Java 桥，图标选择器与本地 SAF 安装/备份无从落地，一并藏掉 */
if (!HAS_BRIDGE) {
  ['iconSec', 'iconGrid', 'apkInstallBox', 'hisBackupBox'].forEach(function(id){
    var el = document.getElementById(id);
    if (el) el.style.display = 'none';
  });
}
/* 系统返回手势 / 返回键：按视觉层级由顶到底逐层关闭弹层与子页，仅在干净主界面才退出 App */
window.__onBack = function(){
  var rk = document.getElementById('risk');
  if (rk && rk.classList.contains('show')) return 'exit';
  var md = document.getElementById('modal');
  if (md && md.classList.contains('show')){ md.classList.remove('show'); return 'handled'; }
  var al = document.getElementById('alert');
  if (al && al.classList.contains('show')){ al.classList.remove('show'); return 'handled'; }
  var rl = document.getElementById('rules');
  if (rl && rl.classList.contains('show')){ closeRules(); return 'handled'; }
  var ry = document.getElementById('relay');
  if (ry && ry.classList.contains('show')){ closeRelay(); return 'handled'; }
  var hs = document.getElementById('history');
  if (hs && hs.classList.contains('show')){ closeHistory(); return 'handled'; }
  var ml = document.getElementById('millet');
  if (ml && ml.classList.contains('show')){ ml.classList.remove('show'); return 'handled'; }
  var tn = document.getElementById('tune');
  if (tn && tn.classList.contains('show')){ tn.classList.remove('show'); return 'handled'; }
  var st = document.getElementById('settings');
  if (st && st.classList.contains('show')){ closeSettings(); return 'handled'; }
  var q = document.getElementById('q');
  if (q && q.value){ q.value = ''; render(); return 'handled'; }
  return 'exit';
};

bindOpt();
window.load = load;
if (HAS_BRIDGE) loadSafetyStatus();
load();
</script>
</body>
</html>
'''
