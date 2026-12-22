package com.notiisland;

import android.app.Application;
import android.content.Context;
import android.os.Message;
import android.service.notification.NotificationListenerService;
import android.service.notification.StatusBarNotification;

import de.robv.android.xposed.IXposedHookLoadPackage;
import de.robv.android.xposed.XC_MethodHook;
import de.robv.android.xposed.XposedBridge;
import de.robv.android.xposed.XposedHelpers;
import de.robv.android.xposed.callbacks.XC_LoadPackage;

/**
 * 시스템 UI 프로세스에 들어가 알림 도착/삭제 이벤트를 가로챈다.
 * 1순위: 프레임워크 NotificationListenerService$MyHandler (기기마다 거의 동일)
 * 2순위: 시스템 UI의 NotificationListener (AOSP 클래스 이름)
 */
public class HookEntry implements IXposedHookLoadPackage {
    static final String TAG = "NotiIsland: ";

    @Override
    public void handleLoadPackage(XC_LoadPackage.LoadPackageParam lp) {
        if (!lp.isFirstApplication) return;
        if (!"com.android.systemui".equals(lp.packageName)) {
            // LSPosed 범위에 직접 추가한 앱: 유심이 1개로 보이게 한다
            OneSim.install(lp);
            return;
        }

        XposedHelpers.findAndHookMethod(Application.class, "onCreate", new XC_MethodHook() {
            @Override
            protected void afterHookedMethod(MethodHookParam param) {
                IslandController.init((Context) param.thisObject);
            }
        });

        if (!hookFrameworkHandler()) hookSystemUiListener(lp.classLoader);
        hookHeadsUp(lp.classLoader);
        hookStatusBar(lp.classLoader);
        hookShade(lp.classLoader);
        hookFace(lp.classLoader);
    }

    // ------------------------------------------------------------ 상태 표시줄 뷰

    private void hookStatusBar(ClassLoader cl) {
        try {
            Class<?> c = XposedHelpers.findClass("com.android.systemui.statusbar.phone.PhoneStatusBarView", cl);
            XposedBridge.hookAllMethods(c, "onFinishInflate", new XC_MethodHook() {
                @Override
                protected void afterHookedMethod(MethodHookParam param) {
                    IslandController.onStatusBarView((android.view.View) param.thisObject);
                }
            });
            XposedBridge.hookAllMethods(c, "onAttachedToWindow", new XC_MethodHook() {
                @Override
                protected void afterHookedMethod(MethodHookParam param) {
                    if (IslandController.sbRoot != param.thisObject) {
                        IslandController.onStatusBarView((android.view.View) param.thisObject);
                    }
                }
            });
            XposedBridge.log(TAG + "상태 표시줄 후킹 완료");
        } catch (Throwable t) {
            XposedBridge.log(TAG + "상태 표시줄 후킹 실패 (아이콘 피하기/숨기기 사용 불가): " + t);
        }
    }

    // ------------------------------------------------------------ 알림 센터 펼침

    private static float fractionOf(Object[] args) {
        if (args == null) return -1;
        for (Object a : args) {
            if (a instanceof Float) return (Float) a;
            if (a != null) {
                try {
                    Object f = XposedHelpers.callMethod(a, "getFraction");
                    if (f instanceof Float) return (Float) f;
                } catch (Throwable ignored) {
                }
            }
        }
        return -1;
    }

    private void hookShade(ClassLoader cl) {
        StringBuilder ok = new StringBuilder();
        try {
            Class<?> c = XposedHelpers.findClass("com.android.systemui.shade.ShadeExpansionStateManager", cl);
            if (!XposedBridge.hookAllMethods(c, "onPanelExpansionChanged", new XC_MethodHook() {
                @Override
                protected void afterHookedMethod(MethodHookParam param) {
                    float f = fractionOf(param.args);
                    if (f >= 0) IslandController.onShadeFraction(f);
                }
            }).isEmpty()) ok.append("ShadeExpansionStateManager ");
        } catch (Throwable ignored) {
        }
        String[] panels = {"com.android.systemui.shade.NotificationPanelViewController",
                "com.android.systemui.statusbar.phone.NotificationPanelViewController"};
        for (String name : panels) {
            try {
                Class<?> c = XposedHelpers.findClass(name, cl);
                XC_MethodHook h = new XC_MethodHook() {
                    @Override
                    protected void afterHookedMethod(MethodHookParam param) {
                        try {
                            Object f = XposedHelpers.callMethod(param.thisObject, "getExpandedFraction");
                            if (f instanceof Float) IslandController.onShadeFraction((Float) f);
                        } catch (Throwable ignored) {
                        }
                    }
                };
                int n = XposedBridge.hookAllMethods(c, "setExpandedHeightInternal", h).size()
                        + XposedBridge.hookAllMethods(c, "setExpandedFraction", h).size();
                if (n > 0) ok.append(c.getSimpleName()).append(' ');
            } catch (Throwable ignored) {
            }
        }
        XposedBridge.log(TAG + (ok.length() > 0 ? "알림 센터 펼침 후킹: " + ok
                : "알림 센터 펼침 후킹 대상을 찾지 못함 (알림 센터 열 때 숨기기 사용 불가)"));
    }

    // ------------------------------------------------------------ 얼굴 인식

    private static final java.util.Set<Class<?>> faceCallbackHooked =
            java.util.Collections.synchronizedSet(new java.util.HashSet<>());

    private void hookFace(ClassLoader cl) {
        StringBuilder ok = new StringBuilder();
        // 1) 프레임워크 FaceManager.authenticate → 넘겨진 콜백 클래스를 후킹
        try {
            Class<?> fm = XposedHelpers.findClass("android.hardware.face.FaceManager", null);
            final Class<?> cbBase = XposedHelpers.findClass(
                    "android.hardware.face.FaceManager$AuthenticationCallback", null);
            if (!XposedBridge.hookAllMethods(fm, "authenticate", new XC_MethodHook() {
                @Override
                protected void beforeHookedMethod(MethodHookParam param) {
                    for (Object a : param.args) {
                        if (a != null && cbBase.isInstance(a)) {
                            hookFaceCallback(a.getClass(), cbBase);
                            IslandController.onFace(0);
                            return;
                        }
                    }
                }
            }).isEmpty()) ok.append("FaceManager ");
        } catch (Throwable ignored) {
        }
        // 2) 잠금 화면 KeyguardUpdateMonitor 의 얼굴 처리 함수
        try {
            Class<?> kum = XposedHelpers.findClass("com.android.keyguard.KeyguardUpdateMonitor", cl);
            int n = 0;
            for (java.lang.reflect.Method m : kum.getDeclaredMethods()) {
                String nm = m.getName();
                final int st;
                if (nm.equals("handleFaceAuthenticated")) st = 1;
                else if (nm.equals("handleFaceAuthFailed")) st = 2;
                else if (nm.equals("handleFaceAcquired")) st = 0;
                else if (nm.equals("handleFaceError")) st = -1;
                else continue;
                XposedBridge.hookMethod(m, new XC_MethodHook() {
                    @Override
                    protected void afterHookedMethod(MethodHookParam param) {
                        IslandController.onFace(st == -1 ? errorState(param.args) : st);
                    }
                });
                n++;
            }
            if (n > 0) ok.append("KeyguardUpdateMonitor(").append(n).append(") ");
        } catch (Throwable ignored) {
        }
        XposedBridge.log(TAG + (ok.length() > 0 ? "얼굴 인식 후킹: " + ok
                : "얼굴 인식 후킹 대상을 찾지 못함"));
    }

    /** 얼굴 오류 코드: 잠김(7, 9)은 실패로, 나머지(취소 5 등)는 중단으로 */
    private static int errorState(Object[] args) {
        if (args != null) {
            for (Object a : args) {
                if (a instanceof Integer) {
                    int code = (Integer) a;
                    return code == 7 || code == 9 ? 2 : -1;
                }
            }
        }
        return -1;
    }

    private static void hookFaceCallback(Class<?> c, Class<?> base) {
        for (Class<?> k = c; k != null && k != base && k != Object.class; k = k.getSuperclass()) {
            if (!faceCallbackHooked.add(k)) return;
            for (java.lang.reflect.Method m : k.getDeclaredMethods()) {
                final int st;
                switch (m.getName()) {
                    case "onAuthenticationSucceeded": st = 1; break;
                    case "onAuthenticationFailed": st = 2; break;
                    case "onAuthenticationError": st = -1; break;
                    default: continue;
                }
                try {
                    XposedBridge.hookMethod(m, new XC_MethodHook() {
                        @Override
                        protected void beforeHookedMethod(MethodHookParam param) {
                            IslandController.onFace(st == -1 ? errorState(param.args) : st);
                        }
                    });
                } catch (Throwable ignored) {
                }
            }
            XposedBridge.log(TAG + "얼굴 인식 콜백 후킹: " + k.getName());
        }
    }

    /** 시스템 배너 차단: 상단 팝업(헤즈업) 여부를 정하는 시스템 UI 함수를 가로챈다 */
    private void hookHeadsUp(ClassLoader cl) {
        String[] classes = {
                "com.android.systemui.statusbar.notification.interruption.NotificationInterruptStateProviderImpl",
                "com.android.systemui.statusbar.notification.interruption.NotificationInterruptStateProviderWrapper",
        };
        boolean any = false;
        for (String name : classes) {
            try {
                Class<?> c = XposedHelpers.findClass(name, cl);
                XposedBridge.hookAllMethods(c, "shouldHeadsUp", new XC_MethodHook() {
                    @Override
                    protected void afterHookedMethod(MethodHookParam param) {
                        if (!(param.getResult() instanceof Boolean) || !((Boolean) param.getResult())) return;
                        if (param.args.length == 0) return;
                        StatusBarNotification sbn = sbnOf(param.args[0]);
                        if (IslandController.shouldBlockBanner(sbn)) param.setResult(false);
                    }
                });
                any = true;
            } catch (Throwable ignored) {
            }
        }
        XposedBridge.log(TAG + (any ? "배너 차단 후킹 완료" : "배너 차단 대상을 찾지 못함 (이 기기에서는 배너 차단이 작동하지 않을 수 있음)"));
    }

    private static StatusBarNotification sbnOf(Object entry) {
        if (entry instanceof StatusBarNotification) return (StatusBarNotification) entry;
        try {
            Object o = XposedHelpers.callMethod(entry, "getSbn");
            if (o instanceof StatusBarNotification) return (StatusBarNotification) o;
        } catch (Throwable ignored) {
        }
        try {
            Object o = XposedHelpers.getObjectField(entry, "mSbn");
            if (o instanceof StatusBarNotification) return (StatusBarNotification) o;
        } catch (Throwable ignored) {
        }
        return null;
    }

    private static int staticInt(Class<?> c, String name, int def) {
        try {
            return XposedHelpers.getStaticIntField(c, name);
        } catch (Throwable t) {
            return def;
        }
    }

    private boolean hookFrameworkHandler() {
        try {
            Class<?> h = XposedHelpers.findClass(
                    "android.service.notification.NotificationListenerService$MyHandler", null);
            final int posted = staticInt(h, "MSG_ON_NOTIFICATION_POSTED", 1);
            final int removed = staticInt(h, "MSG_ON_NOTIFICATION_REMOVED", 2);
            XposedHelpers.findAndHookMethod(h, "handleMessage", Message.class, new XC_MethodHook() {
                @Override
                protected void beforeHookedMethod(MethodHookParam param) {
                    try {
                        Message m = (Message) param.args[0];
                        if (m == null || m.obj == null) return;
                        if (IslandController.listenerService == null) {
                            try {
                                Object outer = XposedHelpers.getSurroundingThis(param.thisObject);
                                if (outer instanceof NotificationListenerService) {
                                    IslandController.listenerService = (NotificationListenerService) outer;
                                }
                            } catch (Throwable ignored) {
                            }
                        }
                        if (m.what != posted && m.what != removed) return;
                        Object sbn = XposedHelpers.getObjectField(m.obj, "arg1");
                        if (!(sbn instanceof StatusBarNotification)) return;
                        if (m.what == posted) {
                            IslandController.onPosted((StatusBarNotification) sbn);
                        } else {
                            IslandController.onRemoved((StatusBarNotification) sbn);
                        }
                    } catch (Throwable t) {
                        XposedBridge.log(TAG + "handleMessage: " + t);
                    }
                }
            });
            XposedBridge.log(TAG + "프레임워크 알림 핸들러 후킹 완료");
            return true;
        } catch (Throwable t) {
            XposedBridge.log(TAG + "프레임워크 후킹 실패, 대체 경로 사용: " + t);
            return false;
        }
    }

    private void hookSystemUiListener(ClassLoader cl) {
        try {
            Class<?> c = XposedHelpers.findClass("com.android.systemui.statusbar.NotificationListener", cl);
            XposedBridge.hookAllMethods(c, "onNotificationPosted", new XC_MethodHook() {
                @Override
                protected void afterHookedMethod(MethodHookParam param) {
                    if (param.thisObject instanceof NotificationListenerService) {
                        IslandController.listenerService = (NotificationListenerService) param.thisObject;
                    }
                    if (param.args.length > 0 && param.args[0] instanceof StatusBarNotification) {
                        IslandController.onPosted((StatusBarNotification) param.args[0]);
                    }
                }
            });
            XposedBridge.hookAllMethods(c, "onNotificationRemoved", new XC_MethodHook() {
                @Override
                protected void afterHookedMethod(MethodHookParam param) {
                    if (param.args.length > 0 && param.args[0] instanceof StatusBarNotification) {
                        IslandController.onRemoved((StatusBarNotification) param.args[0]);
                    }
                }
            });
            XposedBridge.log(TAG + "시스템 UI NotificationListener 후킹 완료");
        } catch (Throwable t) {
            XposedBridge.log(TAG + "알림 후킹 실패: " + t);
        }
    }
}
