# Pak Choob Inventory v4.2 - Safe R8 / ProGuard Rules

# Room Database, DAOs, and Entities
-keep class * extends androidx.room.RoomDatabase
-keep @androidx.room.Entity class * { *; }
-keep @androidx.room.Dao interface * { *; }
-keep class ir.pakchoob.inventory.data.** { *; }
-keep class ir.pakchoob.inventory.util.ImportResult { *; }
-keep class ir.pakchoob.inventory.util.MasterImportSummary { *; }
-keep class ir.pakchoob.inventory.util.SessionStockImportSummary { *; }
-keep class ir.pakchoob.inventory.util.LocationImportSummary { *; }
-keep class ir.pakchoob.inventory.util.MergedDeviceLog { *; }
-keep class ir.pakchoob.inventory.util.MultiDeviceMergeResult { *; }
-dontwarn androidx.room.paging.**

# FileProvider & AndroidX Core
-keep class androidx.core.content.FileProvider { *; }

# CameraX & Offline ML Kit Barcode Scanner
-keep class androidx.camera.** { *; }
-keep class com.google.mlkit.** { *; }
-keep class com.google.android.gms.** { *; }
-dontwarn com.google.mlkit.**
-dontwarn com.google.android.gms.**
-dontwarn com.google.android.odml.**
-dontwarn javax.annotation.**
-dontwarn org.bouncycastle.**

# Kotlin Coroutines
-keepnames class kotlinx.coroutines.internal.MainDispatcherFactory {}
-keepnames class kotlinx.coroutines.CoroutineExceptionHandler {}
-dontwarn kotlinx.coroutines.**
