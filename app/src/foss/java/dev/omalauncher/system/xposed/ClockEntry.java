package dev.omalauncher.system.xposed;

import android.content.SharedPreferences;
import android.widget.TextView;

import java.lang.reflect.Method;
import java.lang.reflect.Modifier;

import io.github.libxposed.api.XposedModule;

public final class ClockEntry extends XposedModule implements SharedPreferences.OnSharedPreferenceChangeListener {
    private boolean systemUi;
    private SharedPreferences options;
    private volatile ClockStyle style;

    @Override
    public void onModuleLoaded(ModuleLoadedParam param) {
        systemUi = !param.isSystemServer() && ClockStyle.SYSTEM_UI.equals(param.getProcessName());
    }

    @Override
    public void onPackageReady(PackageReadyParam param) {
        if (!systemUi || !param.isFirstPackage() || !ClockStyle.SYSTEM_UI.equals(param.getPackageName())) return;
        try {
            if ((getFrameworkProperties() & PROP_CAP_REMOTE) == 0) return;
            Class<?> clock = Class.forName("com.android.systemui.statusbar.policy.Clock", false, param.getClassLoader());
            if (!TextView.class.isAssignableFrom(clock)) return;
            Method time = clock.getDeclaredMethod("getSmallTime");
            if (time.getReturnType() != CharSequence.class || Modifier.isStatic(time.getModifiers())
                    || Modifier.isAbstract(time.getModifiers())) return;

            options = getRemotePreferences(ClockStyle.GROUP);
            hook(time).setExceptionMode(ExceptionMode.PROTECTIVE).intercept(chain -> {
                Object original = chain.proceed();
                ClockStyle current = style;
                return current != null && original instanceof CharSequence
                        ? current.format((CharSequence) original) : original;
            });
            options.registerOnSharedPreferenceChangeListener(this);
            onSharedPreferenceChanged(options, null);
        } catch (ReflectiveOperationException | LinkageError | RuntimeException unavailable) {
            style = null;
        }
    }

    @Override
    public void onSharedPreferenceChanged(SharedPreferences preferences, String key) {
        try {
            style = new ClockStyle(options.getBoolean(ClockStyle.BOLD, false),
                    options.getBoolean(ClockStyle.DATE, false));
        } catch (RuntimeException unavailable) {
            style = null;
        }
    }
}
