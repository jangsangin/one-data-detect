package com.leseraphim.onesim;

import android.telecom.PhoneAccountHandle;
import android.telecom.TelecomManager;
import android.telephony.SubscriptionInfo;
import android.telephony.SubscriptionManager;
import android.telephony.TelephonyManager;
import android.util.Log;

import java.lang.reflect.Method;
import java.lang.reflect.Modifier;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.HashSet;
import java.util.List;
import java.util.Set;
import java.util.concurrent.ConcurrentHashMap;

import io.github.libxposed.api.XposedInterface;
import io.github.libxposed.api.XposedModule;

/**
 * LSPosed에서 체크한 앱의 프로세스 안에서만 유심이 1개로 보이게 한다.
 *
 * 데이터로 쓰는 유심을 남기고, 항상 "슬롯 0"으로 보여준다. 실제로 유심 2가 남더라도
 * 앱이 0번 슬롯만 훑으면 찾을 수 있어야 하기 때문이다.
 *
 * 프레임워크 내부에서 이어지는 호출은 실제 값을 써야 하므로, 후킹한 메서드가
 * 겹쳐 호출되면 가장 바깥 호출만 바꾼다(DEPTH). 단, "기본 유심 ID"는 내부에서도
 * 남긴 유심을 가리켜야 하므로 항상 바꾼다(everyDepth).
 */
public class OneSim extends XposedModule {
    private static final String TAG = "OneSim";
    private static final int INVALID = -1;

    /** 여기에 적용하면 전화 기능 자체가 망가질 수 있어 체크해도 무시한다. */
    private static final Set<String> BLOCKED = new HashSet<>(Arrays.asList(
            "android", "system", "com.android.phone", "com.android.systemui",
            "com.android.server.telecom", "com.android.providers.telephony"));

    /** 유심별 값이 쉼표로 이어지는 시스템 속성. */
    private static final Set<String> PER_SIM_PROPS = new HashSet<>(Arrays.asList(
            "gsm.sim.state", "gsm.sim.operator.numeric", "gsm.sim.operator.alpha",
            "gsm.sim.operator.iso-country", "gsm.operator.numeric", "gsm.operator.alpha",
            "gsm.operator.iso-country", "gsm.operator.isroaming", "gsm.network.type",
            "gsm.current.phone-type"));

    private final ThreadLocal<int[]> depth = ThreadLocal.withInitial(() -> new int[1]);
    /** 남길 유심을 찾는 중에는 어떤 값도 바꾸지 않는다. */
    private final ThreadLocal<Boolean> finding = ThreadLocal.withInitial(() -> false);
    private final Set<String> seen = ConcurrentHashMap.newKeySet();
    private volatile Kept cached;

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

    /** 후킹된 호출 한 번. before에서 결과를 정하면 원래 메서드를 부르지 않는다. */
    private static final class Call {
        final Object self;
        final Object[] args;
        Object result;
        boolean done;
        boolean argsChanged;

        Call(XposedInterface.Chain chain) {
            self = chain.getThisObject();
            args = chain.getArgs().toArray();
        }

        void finish(Object value) {
            result = value;
            done = true;
        }

        void setArg(int i, Object value) {
            args[i] = value;
            argsChanged = true;
        }

        /** 첫 인자가 정수면 그 값, 아니면 null. */
        Integer firstInt() {
            return args.length > 0 && args[0] instanceof Integer ? (Integer) args[0] : null;
        }
    }

    private abstract class Hook implements XposedInterface.Hooker {
        void before(Call c, Kept k) {
        }

        void after(Call c, Kept k) {
        }

        boolean everyDepth() {
            return false;
        }

        @Override
        public final Object intercept(XposedInterface.Chain chain) throws Throwable {
            int[] d = depth.get();
            d[0]++;
            try {
                if (finding.get() || (d[0] != 1 && !everyDepth())) return chain.proceed();
                if (d[0] == 1) note(chain);
                Call c = new Call(chain);
                before(c, kept());
                if (!c.done) {
                    c.result = c.argsChanged ? chain.proceed(c.args) : chain.proceed();
                    after(c, kept());
                }
                return c.result;
            } finally {
                d[0]--;
            }
        }
    }

    /** 대상 앱이 무엇으로 검사하는지 로그로 알 수 있게 메서드마다 한 번씩만 남긴다. */
    private void note(XposedInterface.Chain chain) {
        String name = chain.getExecutable().getDeclaringClass().getSimpleName()
                + "." + chain.getExecutable().getName();
        if (!name.startsWith("SystemProperties") && seen.add(name)) {
            log(Log.INFO, TAG, "호출됨 " + name);
        }
    }

    @Override
    public void onPackageLoaded(PackageLoadedParam param) {
        if (!param.isFirstPackage() || BLOCKED.contains(param.getPackageName())) return;
        int n = hookSubscriptions() + hookInfo() + hookTelephony() + hookTelecom() + hookProps();
        log(Log.INFO, TAG, param.getPackageName() + " 적용, 후킹 " + n + "개");
    }

    // ---- SubscriptionManager ----

    private int hookSubscriptions() {
        Class<?> c = SubscriptionManager.class;
        int n = hookAll(c, new Hook() {
            @Override
            void after(Call c, Kept k) {
                if (!(c.result instanceof List)) return;
                List<Object> out = new ArrayList<>();
                for (Object o : (List<?>) c.result) {
                    if (o instanceof SubscriptionInfo
                            && ((SubscriptionInfo) o).getSubscriptionId() == k.subId) out.add(o);
                }
                c.result = out;
            }
        }, "getActiveSubscriptionInfoList", "getCompleteActiveSubscriptionInfoList",
                "getAvailableSubscriptionInfoList", "getAccessibleSubscriptionInfoList",
                "getAllSubscriptionInfoList");

        n += hookAll(c, new Hook() {
            @Override
            void after(Call c, Kept k) {
                if (!(c.result instanceof int[])) return;
                boolean has = false;
                for (int id : (int[]) c.result) has |= id == k.subId;
                c.result = has ? new int[]{k.subId} : new int[0];
            }
        }, "getActiveSubscriptionIdList", "getCompleteActiveSubscriptionIdList");

        n += hookAll(c, new Hook() {
            @Override
            void after(Call c, Kept k) {
                if (c.result instanceof Integer && (Integer) c.result > 1) c.result = 1;
            }
        }, "getActiveSubscriptionInfoCount", "getActiveSubscriptionInfoCountMax");

        n += hookAll(c, new Hook() {
            @Override
            void before(Call c, Kept k) {
                Integer id = c.firstInt();
                if (id != null && isOtherSub(id, k)) c.finish(null);
            }
        }, "getActiveSubscriptionInfo");

        n += hookAll(c, slotHook(null),
                "getActiveSubscriptionInfoForSimSlotIndex", "getSubscriptionIds");
        n += hookAll(c, slotHook(INVALID), "getSubscriptionId");

        n += hookAll(c, new Hook() {
            @Override
            void after(Call c, Kept k) {
                if (c.result instanceof Integer && isOtherSub((Integer) c.result, k)) {
                    c.result = k.subId;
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
        n += hookAll(c, new Hook() {
            @Override
            void after(Call c, Kept k) {
                Integer slot = c.firstInt();
                if (slot != null && slot == k.slot) c.result = true;
            }
        }, "isValidPhoneId", "isValidSlotIndex");
        return n;
    }

    private int hookInfo() {
        return hookAll(SubscriptionInfo.class, new Hook() {
            @Override
            void after(Call c, Kept k) {
                if (((SubscriptionInfo) c.self).getSubscriptionId() == k.subId) c.result = 0;
            }
        }, "getSimSlotIndex");
    }

    // ---- TelephonyManager ----

    private int hookTelephony() {
        Class<?> c = TelephonyManager.class;
        int n = hookAll(c, constant(1), "getPhoneCount", "getActiveModemCount",
                "getSupportedModemCount", "getMaxNumberOfSimultaneouslyActiveSims");
        n += hookAll(c, constant(TelephonyManager.MULTISIM_NOT_SUPPORTED_BY_HARDWARE),
                "isMultiSimSupported");
        n += hookAll(c, constant(false), "isMultiSimEnabled");

        // 인자 없는 오버로드도 함께 후킹된다. 그쪽은 값을 바꾸지 않고, 내부에서
        // 실제 슬롯 번호로 다시 호출할 때 번호가 두 번 바뀌는 것만 막는다.
        n += hookAll(c, slotHook(TelephonyManager.SIM_STATE_ABSENT), "getSimState");
        n += hookAll(c, slotHook(null), "getDeviceId", "getImei", "getMeid");
        n += hookAll(c, slotHook(""), "getNetworkCountryIso");
        n += hookAll(c, slotHook(false), "hasIccCard");

        // 속성 값이 이미 한 개로 줄어든 목록이면 첫 번째를 읽게 한다.
        n += hookAll(c, new Hook() {
            @Override
            void before(Call c, Kept k) {
                if (c.firstInt() != null && c.args.length > 1 && c.args[1] instanceof List
                        && ((List<?>) c.args[1]).size() == 1) {
                    c.setArg(0, 0);
                }
            }
        }, "getTelephonyProperty");
        return n;
    }

    // ---- TelecomManager: 통화용 계정 목록도 유심 수만큼 나온다 ----

    private int hookTelecom() {
        return hookAll(TelecomManager.class, new Hook() {
            @Override
            void after(Call c, Kept k) {
                if (!(c.result instanceof List) || ((List<?>) c.result).size() < 2) return;
                for (Object o : (List<?>) c.result) {
                    if (o instanceof PhoneAccountHandle
                            && String.valueOf(k.subId).equals(((PhoneAccountHandle) o).getId())) {
                        List<Object> out = new ArrayList<>();
                        out.add(o);
                        c.result = out;
                        return;
                    }
                }
            }
        }, "getCallCapablePhoneAccounts");
    }

    // ---- SystemProperties ----

    private int hookProps() {
        Class<?> sp;
        try {
            sp = Class.forName("android.os.SystemProperties");
        } catch (Throwable t) {
            log(Log.WARN, TAG, "시스템 속성을 후킹할 수 없음", t);
            return 0;
        }
        return hookAll(sp, new Hook() {
            @Override
            void after(Call c, Kept k) {
                if (!(c.args[0] instanceof String) || !(c.result instanceof String)) return;
                String key = (String) c.args[0];
                if (key.equals("persist.radio.multisim.config")) {
                    c.result = c.args.length > 1 && c.args[1] != null ? c.args[1] : "";
                } else if (PER_SIM_PROPS.contains(key)) {
                    c.result = pick((String) c.result, k.slot);
                }
            }
        }, "get");
    }

    /** "LOADED,ABSENT" 에서 slot번째 값만. 값 안의 쉼표는 "\,"로 적혀 있다. */
    private static String pick(String value, int slot) {
        String[] parts = value.split("(?<!\\\\),", -1);
        if (parts.length < 2) return value;
        return slot < parts.length ? parts[slot] : "";
    }

    // ---- 공통 ----

    private Hook constant(final Object value) {
        return new Hook() {
            @Override
            void before(Call c, Kept k) {
                c.finish(value);
            }
        };
    }

    /** 앱이 보는 슬롯 0 → 남긴 유심의 실제 슬롯, 그 외 슬롯 → 유심 없음. */
    private Hook slotHook(final Object absent) {
        return new Hook() {
            @Override
            void before(Call c, Kept k) {
                Integer slot = c.firstInt();
                if (slot == null) return;
                if (slot == 0) c.setArg(0, k.slot);
                else if (slot > 0) c.finish(absent);
            }
        };
    }

    /** 유효한 구독 ID인데 남긴 유심이 아닌 경우. Integer.MAX_VALUE는 "기본값" 표시. */
    private static boolean isOtherSub(int subId, Kept k) {
        return k.subId != INVALID && subId >= 0 && subId != Integer.MAX_VALUE && subId != k.subId;
    }

    /** 이름이 같은 메서드를 모두 후킹한다. 버전에 따라 없는 이름은 건너뛴다. */
    private int hookAll(Class<?> c, Hook h, String... names) {
        Set<String> wanted = new HashSet<>(Arrays.asList(names));
        int n = 0;
        for (Method m : c.getDeclaredMethods()) {
            if (!wanted.contains(m.getName()) || Modifier.isAbstract(m.getModifiers())) continue;
            try {
                hook(m).intercept(h);
                n++;
            } catch (Throwable t) {
                log(Log.WARN, TAG, "후킹 실패 " + m.getName(), t);
            }
        }
        return n;
    }

    /** 후킹 콜백 안에서만 불린다. 잠깐 캐시해서 호출마다 다시 찾지 않게 한다. */
    private Kept kept() {
        Kept k = cached;
        if (k != null && System.nanoTime() - k.at < 2_000_000_000L) return k;
        finding.set(true);
        try {
            k = findKept();
        } finally {
            finding.set(false);
        }
        cached = k;
        return k;
    }

    /** 데이터 유심. 없으면 처음으로 찾은 활성 유심. 모두 권한 없이 읽을 수 있다. */
    private static Kept findKept() {
        int id = SubscriptionManager.getDefaultDataSubscriptionId();
        int slot = SubscriptionManager.getSlotIndex(id);
        if (id >= 0 && slot >= 0) return new Kept(slot, id);
        for (slot = 0; slot < 2; slot++) {
            id = subIdOf(slot);
            // 빈 슬롯에 가짜 ID를 주는 버전이 있어 되짚어 확인한다.
            if (id >= 0 && SubscriptionManager.getSlotIndex(id) == slot) return new Kept(slot, id);
        }
        return new Kept(0, INVALID);
    }

    private static int subIdOf(int slot) {
        try {
            return SubscriptionManager.getSubscriptionId(slot); // Android 14 이상
        } catch (Throwable ignored) {
        }
        try {
            Object r = SubscriptionManager.class.getMethod("getSubId", int.class).invoke(null, slot);
            return r instanceof int[] && ((int[]) r).length > 0 ? ((int[]) r)[0] : INVALID;
        } catch (Throwable ignored) {
            return INVALID;
        }
    }
}
