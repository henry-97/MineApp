package com.henry.appmanager;

import java.util.HashMap;
import java.util.Map;

/** 由 tools/gen_assets.py 从 frontend.py 的 APP_NAMES 自动生成，请勿手改。 */
public final class AppNames {
    public static final Map<String, String> MAP = new HashMap<String, String>();
    static {
        for (String s : "com.tencent.mm=微信\ncom.tencent.mobileqq=QQ\ncom.tencent.wework=企业微信\ncom.alibaba.android.rimet=钉钉\ncom.eg.android.AlipayGphone=支付宝\ncom.taobao.taobao=淘宝\ncom.taobao.idlefish=闲鱼\ncom.taobao.trip=飞猪\ncom.taobao.etao=一淘\ncom.jingdong.app.mall=京东\ncom.xunmeng.pinduoduo=拼多多\ncom.achievo.vipshop=唯品会\ncom.sankuai.meituan=美团\ncom.sankuai.meituan.takeoutnew=美团外卖\ncom.cainiao.wireless=菜鸟\ncom.tencent.qqlive=腾讯视频\ncom.qiyi.video=爱奇艺\ncom.youku.phone=优酷\ntv.danmaku.bili=哔哩哔哩\ncom.ss.android.ugc.aweme=抖音\ncom.ss.android.ugc.aweme.lite=抖音极速版\ncom.smile.gifmaker=快手\ncom.kuaishou.nebula=快手极速版\ncom.xingin.xhs=小红书\ncom.zhihu.android=知乎\ncom.sina.weibo=微博\ncom.netease.cloudmusic=网易云音乐\ncom.tencent.qqmusic=QQ音乐\ncom.spotify.music=Spotify\ncom.google.android.gms=Google 服务\ncom.android.vending=Google Play\ncom.whatsapp=WhatsApp\ncom.facebook.katana=Facebook\ncom.facebook.orca=Messenger\ncom.instagram.android=Instagram\ncom.autonavi.minimap=高德地图\ncom.baidu.BaiduMap=百度地图\ncom.dragon.read=番茄小说\ncom.mybank.android.phone=网商银行\ncom.antfortune.wealth=蚂蚁财富\ncom.unionpay=云闪付\ncom.carriez.flutter_hbb=RustDesk\ncom.v2ray.ang=v2rayNG\norg.jellyfin.mobile=Jellyfin\ncom.microsoft.office.outlook=Outlook\ncom.tencent.ima=腾讯ima\ncom.xiaomi.market=小米应用商店\ncom.xiaomi.smarthome=米家\ncom.mi.health=小米运动健康\ncom.miui.home=系统桌面\ncom.miui.gallery=相册\ncom.miui.securitycenter=安全中心\ncom.miui.powerkeeper=电量与性能\ncom.miui.voiceassist=小爱同学\ncom.miui.personalassistant=智能助理\ncom.milink.service=小米互联\ncom.xiaomi.aicr=AI 认知服务\ncom.xiaomi.mi_connect_service=小米妙享\ncom.miui.analytics=系统分析\ncom.miui.hybrid=快应用框架\ncom.termux=Termux".split("\n")) {
            int i = s.indexOf('=');
            if (i > 0) MAP.put(s.substring(0, i), s.substring(i + 1));
        }
    }

    private AppNames() { }
}
