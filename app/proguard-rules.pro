# ProGuard / R8 rules for Jay Bhole Gosala Samiti Release builds

# Preserve line numbers and source file attribute for readable Crashlytics / Play Console stack traces
-keepattributes SourceFile,LineNumberTable,*Annotation*,Signature,InnerClasses,EnclosingMethod
-renamesourcefileattribute SourceFile

# Preserve @Keep annotated classes and members (Firestore POJOs, WebView bridge, etc.)
-keep class androidx.annotation.Keep
-keep @androidx.annotation.Keep class * { *; }
-keepclassmembers class * {
    @androidx.annotation.Keep *;
}

# WebView JavascriptInterface (Razorpay Checkout bridge)
-keepattributes JavascriptInterface
-keep class com.example.ui.screens.AndroidRazorpayBridge { *; }
-keepclassmembers class com.example.ui.screens.AndroidRazorpayBridge {
    @android.webkit.JavascriptInterface <methods>;
}
-keepclassmembers class * {
    @android.webkit.JavascriptInterface <methods>;
}

# Firebase Firestore POJOs, enums, and serialization annotations
-keep class com.example.data.model.** { *; }
-keepclassmembers enum com.example.data.model.** {
    public static **[] values();
    public static ** valueOf(java.lang.String);
}
-keepclassmembers class * {
    @com.google.firebase.firestore.PropertyName <fields>;
    @com.google.firebase.firestore.PropertyName <methods>;
    @com.google.firebase.firestore.DocumentId <fields>;
    @com.google.firebase.firestore.ServerTimestamp <fields>;
    @com.google.firebase.firestore.Exclude <fields>;
}

# Credential Manager & Google Identity Services (Google Sign-In)
-keep class androidx.credentials.** { *; }
-keep class com.google.android.libraries.identity.googleid.** { *; }

# ZXing QR code generation and scanning
-keep class com.google.zxing.** { *; }

# CameraX & Android Speech Recognition callbacks
-keep class androidx.camera.** { *; }
-keep class * implements android.speech.RecognitionListener { *; }

# Kotlinx Serialization (Navigation Compose @Serializable routes if used)
-keepclassmembers class **$$serializer {
    static ** INSTANCE;
    kotlinx.serialization.KSerializer serializer(...);
}

# Room Database & WorkManager persistence preservation (prevents WorkDatabase_Impl stripping crash)
-keep class androidx.room.RoomDatabase { *; }
-keep class * extends androidx.room.RoomDatabase {
    <init>();
    *;
}
-keep class androidx.work.impl.** { *; }
-keepclassmembers class androidx.work.impl.** { *; }

# Ktor HTTP client engines loaded via ServiceLoader (prevents OkHttpEngineContainer stripping)
-keep class io.ktor.client.engine.** implements io.ktor.client.HttpClientEngineContainer {
    <init>();
    *;
}
-keepclassmembers class io.ktor.client.engine.** { *; }

