# Strip verbose and debug logcat logging in release builds
-assumenosideeffects class android.util.Log {
    public static int v(...);
    public static int d(...);
}

# Preserve Room database entities and DAOs
-keepclassmembers class * extends androidx.room.RoomDatabase {
    <methods>;
}

# Preserve Retrofit interface methods, Enums, and Gson DTO models
-keepattributes Signature, InnerClasses, EnclosingMethod, *Annotation*
-keepclassmembers enum * { *; }
-keep class com.prodigit.bodhiattendance.data.remote.** { *; }
-keep class com.prodigit.bodhiattendance.core.device.DeviceEvidence* { *; }
-keep class com.prodigit.bodhiattendance.ui.devicereplacement.*Request { *; }
-keep class com.prodigit.bodhiattendance.ui.devicereplacement.*Response { *; }
