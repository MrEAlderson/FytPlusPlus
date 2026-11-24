package de.marcely.fytplusplus;

import android.text.TextUtils;
import android.util.Log;

import java.lang.reflect.Method;

/**
 * Gives access to the system properties store. The system properties store contains a list of
 * string key-value pairs.
 */
public class SystemProperties {

    private static final Class<?> SP = getSystemPropertiesClass();

    // Looked up once instead of on every call. Null if unavailable: invoking it then throws,
    // which every caller already catches and answers with its fallback value, as before.
    private static final Method GET = findMethod("get", String.class);
    private static final Method GET_DEF = findMethod("get", String.class, String.class);
    private static final Method GET_BOOLEAN = findMethod("getBoolean", String.class, boolean.class);
    private static final Method GET_INT = findMethod("getInt", String.class, int.class);
    private static final Method GET_LONG = findMethod("getLong", String.class, long.class);

    /**
     * Get the value for the given key.
     */
    public static String get(String key) {
        try {
            return (String) GET.invoke(null, key);
        } catch (Exception e) {
            return null;
        }
    }

    public static boolean exists(String key) {
        final String val = get(key);

        return val != null && !TextUtils.isEmpty(val);
    }

    /**
     * Get the value for the given key.
     *
     * @return if the key isn't found, return def if it isn't null, or an empty string otherwise
     */
    public static String get(String key, String def) {
        try {
            return (String) GET_DEF.invoke(null, key, def);
        } catch (Exception e) {
            return def;
        }
    }

    /**
     * Get the value for the given key, returned as a boolean. Values 'n', 'no', '0', 'false' or
     * 'off' are considered false. Values 'y', 'yes', '1', 'true' or 'on' are considered true. (case
     * sensitive). If the key does not exist, or has any other value, then the default result is
     * returned.
     *
     * @param key
     *     the key to lookup
     * @param def
     *     a default value to return
     * @return the key parsed as a boolean, or def if the key isn't found or is not able to be
     * parsed as a boolean.
     */
    public static boolean getBoolean(String key, boolean def) {
        try {
            return (Boolean) GET_BOOLEAN
                    .invoke(null, key, def);
        } catch (Exception e) {
            return def;
        }
    }

    /**
     * Get the value for the given key, and return as an integer.
     *
     * @param key
     *     the key to lookup
     * @param def
     *     a default value to return
     * @return the key parsed as an integer, or def if the key isn't found or cannot be parsed
     */
    public static int getInt(String key, int def) {
        try {
            return (Integer) GET_INT.invoke(null, key, def);
        } catch (Exception e) {
            return def;
        }
    }

    /**
     * Get the value for the given key, and return as a long.
     *
     * @param key
     *     the key to lookup
     * @param def
     *     a default value to return
     * @return the key parsed as a long, or def if the key isn't found or cannot be parsed
     */
    public static long getLong(String key, long def) {
        try {
            return (Long) GET_LONG.invoke(null, key, def);
        } catch (Exception e) {
            return def;
        }
    }

    private static Method findMethod(String name, Class<?>... parameterTypes) {
        if (SP == null) return null;
        try {
            return SP.getMethod(name, parameterTypes);
        } catch (Exception e) {
            return null;
        }
    }

    private static Class<?> getSystemPropertiesClass() {
        try {
            return Class.forName("android.os.SystemProperties");
        } catch (ClassNotFoundException shouldNotHappen) {
            return null;
        }
    }

    private SystemProperties() {
        throw new AssertionError("no instances");
    }

}
