package test.wr.probe;

import android.app.Activity;
import android.app.Instrumentation;
import android.content.ComponentName;
import android.content.Intent;
import android.os.Bundle;
import android.os.SystemClock;
import android.util.Log;
import android.view.TextureView;
import android.view.View;
import android.view.ViewGroup;
import java.io.File;
import java.lang.reflect.Method;
import java.nio.file.Files;
import java.util.List;

public class Check extends Instrumentation {
    private static final String PKG = "dev.omalauncher.oml";
    private Activity launcher;
    private Object windows, widgets, slot, id, owner;

    @Override public void onCreate(Bundle args) {
        super.onCreate(args);
        start();
    }

    private static Object call(Object target, String name, Object... args) throws Exception {
        for (Method method : target.getClass().getMethods()) {
            String actual = method.getName();
            if (method.getParameterCount() == args.length && (actual.equals(name) || actual.startsWith(name + "$")))
                return method.invoke(target, args);
        }
        throw new NoSuchMethodException(target.getClass() + "." + name);
    }

    @SuppressWarnings("unchecked")
    private static Object value(String type, String key) throws Exception {
        return Enum.valueOf((Class) Class.forName("dev.omalauncher." + type), key);
    }

    @Override public void onStart() {
        try {
            getTargetContext().getSharedPreferences("launcher", 0).edit().putBoolean("home_role_asked", true)
                    .putBoolean("setup_done", true).commit();
            launcher = startActivitySync(new Intent(Intent.ACTION_MAIN).setClassName(PKG, "dev.omalauncher.MainActivity")
                    .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK));
            File file = new File(getTargetContext().getFilesDir(), "wr-command");
            String previous = "";
            Log.i("WRCheck", "started");
            while (true) {
                SystemClock.sleep(90);
                if (!file.exists()) continue;
                String line = new String(Files.readAllBytes(file.toPath())).trim();
                if (line.equals(previous) || line.isEmpty()) continue;
                previous = line;
                if ("exit".equals(line)) break;
                runOnMainSync(() -> {
                    try {
                        Log.i("WRCheck", line + " => " + dispatch(line.split(" ")[0]));
                    } catch (Exception e) {
                        Log.e("WRCheck", line + " => FAILED " + e, e);
                    }
                });
            }
        } catch (Exception e) {
            Log.e("WRCheck", "instrumentation failed", e);
        } finally {
            finish(0, new Bundle());
        }
    }

    private String texture(View v) {
        if (v instanceof TextureView && v.isShown() && v.getClass().getName().endsWith("AppTexture")) {
            int[] p = new int[2];
            v.getLocationOnScreen(p);
            return " texture=" + p[0] + "," + p[1] + "," + v.getWidth() + "," + v.getHeight();
        }
        if (v instanceof ViewGroup) {
            ViewGroup group = (ViewGroup) v;
            for (int i = 0; i < group.getChildCount(); i++) {
                String result = texture(group.getChildAt(i));
                if (!result.isEmpty()) return result;
            }
        }
        return "";
    }

    private String dispatch(String command) throws Exception {
        if ("init".equals(command)) {
            Object runtime = call(launcher.getApplication(), "getRuntime");
            windows = call(runtime, "getAndroidWindows");
            widgets = call(runtime, "getWidgets");
            if (!(Boolean) call(widgets, "getLoaded")) return "waiting";
            slot = value("widgets.HyprWindow", "Terminal");
            call(widgets, "setHyprland", 1, true);
            Object desk = call(widgets, "hyprLayout", 1);
            id = call(desk, "getId");
            if (((List<?>) call(desk, "getOrder")).isEmpty()) {
                Object defaults = desk.getClass().getConstructor().newInstance();
                call(widgets, "saveHyprland", call(desk, "copy", fields(defaults, id)));
            }
            Object method = value("androidwindow.AndroidMethod", "Shizuku");
            call(windows, "update", call(call(windows, "getSettings"), "copy", true, method, 100, 0, 0));
            call(windows, "loadRecents");
            return "loading";
        }
        if ("recent".equals(command)) {
            List<?> entries = (List<?>) call(windows, "getRecents");
            if (entries == null) return "waiting";
            for (Object entry : entries) {
                if (((ComponentName) call(entry, "getComponent")).getPackageName().equals("test.wr.notes")) {
                    if (!(Boolean) call(windows, "take", id, slot, entry, "Notes")) throw new IllegalStateException("take failed");
                    call(windows, "clearRecents");
                    return "task=" + call(entry, "getTaskId");
                }
            }
            return "missing";
        }
        if ("fresh".equals(command))
            return "open=" + call(windows, "open", id, slot, new ComponentName("test.wr.fresh", "test.wr.fresh.Notes"), "Fresh");
        Object tile = call(windows, "tile", id, slot);
        if ("restore".equals(command)) {
            owner = tile;
            call(windows, "restore", tile);
        } else if ("retry".equals(command)) {
            call(windows, "retry", tile);
        } else if ("dismiss".equals(command)) {
            call(windows, "back", tile);
        }
        tile = call(windows, "tile", id, slot);
        if (tile == null) return "empty";
        return "same=" + (tile == owner) + " live=" + call(tile, "getLive") + " error=" + call(tile, "getError")
                + texture(launcher.getWindow().getDecorView());
    }

    private static Object[] fields(Object defaults, Object id) throws Exception {
        for (Method m : defaults.getClass().getMethods()) if (m.getName().equals("copy")) {
            Object[] fields = new Object[m.getParameterCount()];
            fields[0] = id;
            for (int i = 1; i < fields.length; i++) fields[i] = call(defaults, "component" + (i + 1));
            return fields;
        }
        throw new NoSuchMethodException("copy");
    }
}
