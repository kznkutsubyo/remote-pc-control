# PC Phone Remote Pro — R8 / ProGuard Configuration
-keep class com.pcphoneremote.app.RemoteClient$* { *; }
-keep class com.pcphoneremote.app.UnlockCrypto$* { *; }

# ML Kit Barcode Scanning & CameraX
-keep class com.google.mlkit.** { *; }
-keep class com.google.android.libraries.barhopper.** { *; }
-dontwarn com.google.mlkit.**
-dontwarn javax.annotation.**
-dontwarn org.conscrypt.**
-dontwarn org.bouncycastle.**
-dontwarn org.openjsse.**
