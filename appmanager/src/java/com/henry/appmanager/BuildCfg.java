package com.henry.appmanager;

/** 由 tools/gen_assets.py 自动生成，请勿手改。 */
public final class BuildCfg {
    /** 「自动」档固定用的名称语言：en = 英文名，zh = 中文名。发布时改 frontend.py */
    public static final String AUTO_LANG = "en";

    /** 编译期版本标记：false = 经典版（R8 树摇剔除多通道专有分支），true = 多通道版 */
    public static final boolean IS_MULTI = false;

    /** 当前构建版本；公开识别库会用它做最低版本校验。 */
    public static final String APP_VERSION = "6.6.1";
    public static final int APP_VERSION_CODE = 361;

    /** Exclusive-feedback base URL; default is production. */
    public static final String EX_BASE_URL = "https://feedback.mineapp.download";

    /** Public package-safety dictionary base URL; default is production. */
    public static final String PKG_SAFETY_BASE_URL = "https://www.mineapp.download/rules/";

    private BuildCfg() { }
}
