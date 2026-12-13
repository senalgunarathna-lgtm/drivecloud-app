# Release builds are shrunk. The libraries in use bring their own rules; these keep
# crash reports readable.
-keepattributes SourceFile,LineNumberTable

# WorkManager creates its database and our workers by name, so their constructors must stay
-keep class * extends androidx.room.RoomDatabase { <init>(); }
-keep class * extends androidx.work.ListenableWorker { <init>(android.content.Context, androidx.work.WorkerParameters); }
-keep class * extends androidx.work.InputMerger { <init>(); }
