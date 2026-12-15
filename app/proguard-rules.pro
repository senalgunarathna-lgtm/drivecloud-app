# Release builds are shrunk. The libraries in use bring their own rules; these keep
# crash reports readable.
-keepattributes SourceFile,LineNumberTable

# WorkManager creates its database and our workers by name, so their constructors must stay
-keep class * extends androidx.room.RoomDatabase { <init>(); }
-keep class * extends androidx.work.ListenableWorker { <init>(android.content.Context, androidx.work.WorkerParameters); }
-keep class * extends androidx.work.InputMerger { <init>(); }

# The QR code scanner runs Google's own module, which is found and built by name at run time.
# Shrinking removed parts of it and the scanner crashed with a NullPointerException.
-keep class com.google.android.gms.internal.mlkit_code_scanner.** { *; }
-keep class com.google.mlkit.** { *; }
-keep class com.google.android.gms.codescanner.** { *; }
-dontwarn com.google.android.gms.internal.mlkit_code_scanner.**
