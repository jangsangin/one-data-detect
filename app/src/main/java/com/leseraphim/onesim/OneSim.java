package com.leseraphim.onesim;

import java.util.ArrayList;
import java.util.Arrays;
import java.util.HashSet;
import java.util.List;
import java.util.Set;
import java.util.concurrent.ConcurrentHashMap;

import de.robv.android.xposed.IXposedHookLoadPackage;
import de.robv.android.xposed.XC_MethodHook;
import de.robv.android.xposed.XSharedPreferences;
import de.robv.android.xposed.XposedBridge;
import de.robv.android.xposed.XposedHelpers;
import de.robv.android.xposed.callbacks.XC_LoadPackage.LoadPackageParam;

/**
 * 모듈 앱에서 선택했고 LSPosed 범위에도 들어 있는 앱에만 유심이 1개로 보이게 한다.
 *
 * 남기는 유심은 항상 "슬롯 0"으로 보여준다. 실제로 유심 2를 남기더라도 앱이
 * 0번 슬롯만 훑으면 찾을 수 있어야 하기 때문이다.
 *
 * 프레임워크 내부에서 이어지는 호출은 실제 값을 써야 하므로, 후킹한 메서드가
 * 겹쳐 호출되면 가장 바깥 호출만 바꾼다(DEPTH). 단, "기본 유심 ID"는 내부에서도
 * 남긴 유심을 가리켜야 하므로 항상 바꾼다(everyDepth).
 */
public class OneSim implements IXposedHookLoadPackage {
    private static final String TAG = "OneSim: ";
    private static final String SELF = "com.leseraphim.onesim";
    private static final int INVALID = -1;

    /** 여기에 적용하면 전화 기능 자체가 망가질 수 있어 선택해도 무시한다. */
    private static final Set<String> BLOCKED = new HashSet<>(Arrays.asList(
            SELF, "android", "system", "com.android.phone", "com.android.systemui",
            "com.android.server.telecom", "com.android.providers.telephony"));

    /** 유심별 값이 쉼표로 이어지는 시스템 속성. */
    private static final Set<String> PER_SIM_PROPS = new HashSet<>(Arrays.asList(
            "gsm.sim.state", "gsm.sim.operator.numeric", "gsm.sim.operator.alpha",
            "gsm.sim.operator.iso-country", "gsm.operator.numeric", "gsm.operator.alpha",
            "gsm.operator.iso-country", "gsm.operator.isroaming", "gsm.network.type",
            "gsm.current.phone-type"));

    private static final ThreadLocal<int[]> DEPTH = ThreadLocal.withInitial(() -> new int[1]);
    /** 남길 유심을 찾는 중에는 어떤 값도 바꾸지 않는다. */
    private static final ThreadLocal<Boolean> FINDING = ThreadLocal.withInitial(() -> false);
    private static final Set<String> SEEN = ConcurrentHashMap.newKeySet();

    private static boolean installed;
    private static int mode; // 0 = 데이터 유심, 1 = 유심 1, 2 = 유심 2
    private static Class<?> subManager;
    private static volatile Kept cached;

    /** 남길 유심. subId가 INVALID면 활성 유심이 없는 상태. */
    private static final class Kept {
        final int slot;
        final int subId;
        final long at = System.nanoTime();

        Kept(int slot, int subId) {
            this.slot = slot;
            this.subId = subId;
        }
    }

    private abstract static class Hook extends XC_MethodHook {
        void before(MethodHookParam p, Kept k) {
        }

        void after(MethodHookParam p, Kept k) {
        }

        boolean everyDepth() {
            return false;
        }

        @Override
        protected final void beforeHookedMethod(MethodHookParam p) {
            if (++DEPTH.get()[0] != 1) return;
            String name = p.method.getDeclaringClass().getSimpleName() + "." + p.method.getName();
            // 대상 앱이 무엇으로 검사하는지 로그로 알 수 있게 한 번씩만 남긴다.
            if (!name.startsWith("SystemProperties") && SEEN.add(name)) {
                XposedBridge.log(TAG + "호출됨 " + name);
            }
            before(p, kept());
        }

        @Override
        protected final void afterHookedMethod(MethodHookParam p) {
            try {
                if ((DEPTH.get()[0] == 1 || everyDepth()) && !FINDING.get() && !p.hasThrowable()) {
                    after(p, kept());
                }
            } finally {
                DEPTH.get()[0]--;
            }
        }
    }

    @Override
    public void handleLoadPackage(LoadPackageParam lp) {
        if (!lp.isFirstApplication) return;
        if (BLOCKED.contains(lp.packageName) || BLOCKED.contains(lp.processName)) return;
        synchronized (OneSim.class) {
            if (installed) return;
            installed = true;
        }
        XSharedPreferences prefs = new XSharedPreferences(SELF, "settings");
        Set<String> apps = prefs.getStringSet("apps_sim", null);
        if (apps == null || !apps.contains(lp.packageName)) {
            XposedBridge.log(TAG + lp.packageName + " 건너뜀 (모듈 앱에서 선택하지 않음)");
            return;
        }
        String keep = prefs.getString("sim_keep", "data");
        mode = "1".equals(keep) ? 1 : "2".equals(keep) ? 2 : 0;

        Class<?> tm = XposedHelpers.findClassIfExists("android.telephony.TelephonyManager", null);
        Class<?> si = XposedHelpers.findClassIfExists("android.telephony.SubscriptionInfo", null);
        Class<?> tc = XposedHelpers.findClassIfExists("android.telecom.TelecomManager", null);
        Class<?> sp = XposedHelpers.findClassIfExists("android.os.SystemProperties", null);
        subManager = XposedHelpers.findClassIfExists("android.telephony.SubscriptionManager", null);
        if (tm == null || subManager == null) {
            XposedBridge.log(TAG + "전화 API를 찾지 못함: " + lp.packageName);
            return;
        }
        int n = hookSubscriptions(subManager) + hookTelephony(tm);
        if (si != null) n += hookInfo(si);
        if (tc != null) n += hookTelecom(tc);
        if (sp != null) n += hookProps(sp);
        XposedBridge.log(TAG + lp.packageName + " 적용, 후킹 " + n + "개, 유심 설정 " + mode);
    }

    // ---- SubscriptionManager ----

    private static int hookSubscriptions(Class<?> c) {
        int n = hook(c, new Hook() {
            @Override
            void after(MethodHookParam p, Kept k) {
                if (!(p.getResult() instanceof List)) return;
                List<Object> out = new ArrayList<>();
                for (Object info : (List<?>) p.getResult()) {
                    Object id = XposedHelpers.callMethod(info, "getSubscriptionId");
                    if ((Integer) id == k.subId) out.add(info);
                }
                p.setResult(out);
            }
        }, "getActiveSubscriptionInfoList", "getCompleteActiveSubscriptionInfoList",
                "getAvailableSubscriptionInfoList", "getAccessibleSubscriptionInfoList",
                "getAllSubscriptionInfoList");

        n += hook(c, new Hook() {
            @Override
            void after(MethodHookParam p, Kept k) {
                if (!(p.getResult() instanceof int[])) return;
                for (int id : (int[]) p.getResult()) {
                    if (id == k.subId) {
                        p.setResult(new int[]{id});
                        return;
                    }
                }
                p.setResult(new int[0]);
            }
        }, "getActiveSubscriptionIdList", "getCompleteActiveSubscriptionIdList");

        n += hook(c, new Hook() {
            @Override
            void after(MethodHookParam p, Kept k) {
                if (p.getResult() instanceof Integer && (Integer) p.getResult() > 1) p.setResult(1);
            }
        }, "getActiveSubscriptionInfoCount", "getActiveSubscriptionInfoCountMax");

        n += hook(c, new Hook() {
            @Override
            void before(MethodHookParam p, Kept k) {
                if (k.subId != INVALID && p.args.length > 0 && p.args[0] instanceof Integer
                        && isOtherSub((Integer) p.args[0], k)) {
                    p.setResult(null);
                }
            }
        }, "getActiveSubscriptionInfo");

        n += hook(c, slotHook(null),
                "getActiveSubscriptionInfoForSimSlotIndex", "getSubscriptionIds");
        n += hook(c, slotHook(INVALID), "getSubscriptionId");

        n += hook(c, new Hook() {
            @Override
            void after(MethodHookParam p, Kept k) {
                if (p.getResult() instanceof Integer && k.subId != INVALID
                        && isOtherSub((Integer) p.getResult(), k)) {
                    p.setResult(k.subId);
                }
            }

            @Override
            boolean everyDepth() {
                return true;
            }
        }, "getDefaultSubscriptionId", "getDefaultDataSubscriptionId",
                "getDefaultVoiceSubscriptionId", "getDefaultSmsSubscriptionId",
                "getActiveDataSubscriptionId");

        // 내부에서 실제 슬롯 번호(1)를 "모뎀 수(1)보다 작은가"로 검사하므로,
        // 모뎀 수를 1로 바꾼 채로 두면 남긴 유심 2가 무효 처리된다.
        n += hook(c, new Hook() {
            @Override
            void after(MethodHookParam p, Kept k) {
                if (p.args.length == 1 && p.args[0] instanceof Integer
                        && (Integer) p.args[0] == k.slot) {
                    p.setResult(true);
                }
            }
        }, "isValidPhoneId", "isValidSlotIndex");
        return n;
    }

    private static int hookInfo(Class<?> c) {
        return hook(c, new Hook() {
            @Override
            void after(MethodHookParam p, Kept k) {
                Object id = XposedHelpers.callMethod(p.thisObject, "getSubscriptionId");
                if ((Integer) id == k.subId) p.setResult(0);
            }
        }, "getSimSlotIndex");
    }

    // ---- TelephonyManager ----

    private static int hookTelephony(Class<?> c) {
        int n = hook(c, constant(1), "getPhoneCount", "getActiveModemCount",
                "getSupportedModemCount", "getMaxNumberOfSimultaneouslyActiveSims");
        // MULTISIM_NOT_SUPPORTED_BY_HARDWARE
        n += hook(c, constant(1), "isMultiSimSupported");
        n += hook(c, constant(false), "isMultiSimEnabled");

        // 인자 없는 오버로드도 함께 후킹된다. 그쪽은 값을 바꾸지 않고, 내부에서
        // 실제 슬롯 번호로 다시 호출할 때 번호가 두 번 바뀌는 것만 막는다.
        n += hook(c, slotHook(1), "getSimState"); // 1 = SIM_STATE_ABSENT
        n += hook(c, slotHook(null), "getDeviceId", "getImei", "getMeid");
        n += hook(c, slotHook(""), "getNetworkCountryIso");
        n += hook(c, slotHook(false), "hasIccCard");

        // 속성 값이 이미 한 개로 줄어든 목록이면 첫 번째를 읽게 한다.
        n += hook(c, new Hook() {
            @Override
            void before(MethodHookParam p, Kept k) {
                if (p.args.length > 1 && p.args[0] instanceof Integer
                        && p.args[1] instanceof List && ((List<?>) p.args[1]).size() == 1) {
                    p.args[0] = 0;
                }
            }
        }, "getTelephonyProperty");
        return n;
    }

    // ---- TelecomManager: 통화용 계정 목록도 유심 수만큼 나온다 ----

    private static int hookTelecom(Class<?> c) {
        return hook(c, new Hook() {
            @Override
            void after(MethodHookParam p, Kept k) {
                if (!(p.getResult() instanceof List) || ((List<?>) p.getResult()).size() < 2) return;
                for (Object handle : (List<?>) p.getResult()) {
                    Object id = XposedHelpers.callMethod(handle, "getId");
                    if (String.valueOf(k.subId).equals(id)) {
                        List<Object> out = new ArrayList<>();
                        out.add(handle);
                        p.setResult(out);
                        return;
                    }
                }
            }
        }, "getCallCapablePhoneAccounts");
    }

    // ---- SystemProperties ----

    private static int hookProps(Class<?> c) {
        return hook(c, new Hook() {
            @Override
            void after(MethodHookParam p, Kept k) {
                if (!(p.args[0] instanceof String) || !(p.getResult() instanceof String)) return;
                String key = (String) p.args[0];
                if (key.equals("persist.radio.multisim.config")) {
                    p.setResult(p.args.length > 1 && p.args[1] != null ? p.args[1] : "");
                } else if (PER_SIM_PROPS.contains(key)) {
                    p.setResult(pick((String) p.getResult(), k.slot));
                }
            }
        }, "get");
    }

    /** "LOADED,ABSENT" 에서 slot번째 값만. 값 안의 쉼표는 "\,"로 적혀 있다. */
    static String pick(String value, int slot) {
        String[] parts = value.split("(?<!\\\\),", -1);
        if (parts.length < 2) return value;
        return slot < parts.length ? parts[slot] : "";
    }

    // ---- 공통 ----

    private static Hook constant(final Object value) {
        return new Hook() {
            @Override
            void after(MethodHookParam p, Kept k) {
                p.setResult(value);
            }
        };
    }

    /** 앱이 보는 슬롯 0 → 남긴 유심의 실제 슬롯, 그 외 슬롯 → 유심 없음. */
    private static Hook slotHook(final Object absent) {
        return new Hook() {
            @Override
            void before(MethodHookParam p, Kept k) {
                if (p.args.length == 0 || !(p.args[0] instanceof Integer)) return;
                int slot = (Integer) p.args[0];
                if (slot == 0) p.args[0] = k.slot;
                else if (slot > 0) p.setResult(absent);
            }
        };
    }

    /** 유효한 구독 ID인데 남긴 유심이 아닌 경우. Integer.MAX_VALUE는 "기본값" 표시. */
    private static boolean isOtherSub(int subId, Kept k) {
        return subId >= 0 && subId != Integer.MAX_VALUE && subId != k.subId;
    }

    private static int hook(Class<?> c, XC_MethodHook h, String... names) {
        int n = 0;
        for (String name : names) {
            try {
                n += XposedBridge.hookAllMethods(c, name, h).size();
            } catch (Throwable t) {
                XposedBridge.log(TAG + "후킹 실패 " + name + ": " + t);
            }
        }
        return n;
    }

    /** 항상 DEPTH가 1 이상인 상태(후킹 콜백 안)에서만 불리므로 실제 값을 읽는다. */
    private static Kept kept() {
        Kept k = cached;
        if (k != null && System.nanoTime() - k.at < 2_000_000_000L) return k;
        FINDING.set(true);
        try {
            k = findKept();
        } finally {
            FINDING.set(false);
        }
        cached = k;
        return k;
    }

    private static Kept findKept() {
        if (mode == 1 || mode == 2) {
            int id = subIdOf(mode - 1);
            if (id != INVALID) return new Kept(mode - 1, id);
        }
        try {
            int id = (Integer) XposedHelpers.callStaticMethod(subManager, "getDefaultDataSubscriptionId");
            int slot = (Integer) XposedHelpers.callStaticMethod(subManager, "getSlotIndex", id);
            if (id >= 0 && slot >= 0) return new Kept(slot, id);
        } catch (Throwable ignored) {
        }
        for (int slot = 0; slot < 2; slot++) {
            int id = subIdOf(slot);
            if (id != INVALID) return new Kept(slot, id);
        }
        return new Kept(0, INVALID);
    }

    /** 권한 없이 읽을 수 있는 정적 메서드만 쓴다. 버전마다 이름이 다르다. */
    private static int subIdOf(int slot) {
        for (String name : new String[]{"getSubscriptionId", "getSubId"}) {
            try {
                Object r = XposedHelpers.callStaticMethod(subManager, name, slot);
                if (r instanceof int[]) r = ((int[]) r).length > 0 ? ((int[]) r)[0] : INVALID;
                if (r instanceof Integer && (Integer) r >= 0) {
                    // 빈 슬롯에 가짜 ID를 주는 버전이 있어 되짚어 확인한다.
                    int back = (Integer) XposedHelpers.callStaticMethod(subManager, "getSlotIndex", (int) (Integer) r);
                    if (back == slot) return (Integer) r;
                }
            } catch (Throwable ignored) {
            }
        }
        return INVALID;
    }
}
