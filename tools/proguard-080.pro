-keep,allowoptimization class dev.spike.codex.MainActivity { public <init>(); }
-keep,allowoptimization class dev.spike.codex.EngineService { public <init>(); }
-keepnames class dev.spike.codex.ToolchainProbe
-keep enum dev.spike.codex.ToolchainProbe$Status { *; }
-keepnames class dev.spike.codex.AgentContract
-keepnames class dev.spike.codex.PerfTelemetry
-keepnames class okhttp3.internal.publicsuffix.PublicSuffixDatabase
-keepattributes Signature,InnerClasses,EnclosingMethod,*Annotation*
-dontwarn org.conscrypt.**
-dontwarn org.bouncycastle.**
-dontwarn org.openjsse.**
-dontwarn org.codehaus.mojo.animal_sniffer.**
-dontwarn javax.annotation.**
-dontwarn org.slf4j.**
# The JSON loader is explicit. Resource IDs are inlined by aapt2, no reflective R lookup.
# Keep the small public source extension API stable for release review.
-keep,allowoptimization public class dev.spike.codex.ThemeTokens { public *; }
-keep,allowoptimization public enum dev.spike.codex.ThemeTokens$Palette { public *; }
-keep,allowoptimization public interface dev.spike.codex.ThemeProvider { public *; }
-keep,allowoptimization class dev.spike.codex.ApkInstallProvider { public <init>(); }
# API-specific framework references must remain outside the API 26 code path.
-keep class dev.spike.codex.TaskNotification$Api* { *; }
-keep class dev.spike.codex.Downloads$Scoped { *; }
-keep,allowoptimization class dev.spike.codex.OutputProvider { public <init>(); }

# Retain EnumSet's class literal and the constants array across R8 versions.
-keep enum dev.spike.codex.GroupChecks$Fix { *; }
-keep enum dev.spike.codex.Operation { *; }
-keepclassmembers enum * {
    public static **[] values();
    public static ** valueOf(java.lang.String);
}
# app_process enters here without instantiating the host application.
-keep class dev.spike.codex.InspectionDaemon { public static void main(java.lang.String[]); }
