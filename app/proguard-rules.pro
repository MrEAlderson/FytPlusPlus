# FytPlusPlus R8 rules.

# ShizukuImpl calls the private Shizuku.newProcess(String[], String[], String) through reflection.
# It has no direct callers, so R8 would otherwise strip or rename it and every Shizuku command
# would fail with NoSuchMethodException in release builds only.
-keepclassmembers class rikka.shizuku.Shizuku {
    private static rikka.shizuku.ShizukuRemoteProcess newProcess(java.lang.String[], java.lang.String[], java.lang.String);
}
# The returned object is used through java.lang.Process; keep its implementation intact.
-keep class rikka.shizuku.ShizukuRemoteProcess { *; }

# Loaded by Vector (LSPosed) into system_server by the name in META-INF/xposed/java_init.list.
-keep public class de.marcely.fytplusplus.speedfusion.hook.GnssHook { public <init>(); }

# Started by class name with app_process (see AssistantButton.claimButton).
-keep class de.marcely.fytplusplus.assistant.PreferredActivityTool { public static void main(java.lang.String[]); }
