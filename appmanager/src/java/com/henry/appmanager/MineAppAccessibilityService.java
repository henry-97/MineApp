package com.henry.appmanager;

/**
 * Public accessibility component with a stable, user-facing name.
 *
 * The implementation stays in A11yService; this subclass exists so package
 * managers and Settings treat the renamed service as a new component instead
 * of reusing a cached "MineApp应用查找" label.
 */
public class MineAppAccessibilityService extends A11yService {
}
