-keepattributes *Annotation*,Signature,InnerClasses,EnclosingMethod
-keep class com.unidown.app.data.model.** { *; }
-keep class com.unidown.app.data.db.** { *; }

# Gson & Retrofit
-keepclassmembers,allowobfuscation class * {
  @com.google.gson.annotations.SerializedName <fields>;
}

# yt-dlp Android & Jackson VideoInfo mapper
-keep class com.yausername.youtubedl_android.** { *; }
-dontwarn com.yausername.youtubedl_android.**
-keep class com.fasterxml.jackson.** { *; }
-dontwarn com.fasterxml.jackson.**

# FFmpegKit
-keep class com.arthenica.ffmpegkit.** { *; }
-dontwarn com.arthenica.ffmpegkit.**

# OkHttp / Okio / Conscrypt
-dontwarn okhttp3.**
-dontwarn okio.**
-dontwarn org.conscrypt.**
-dontwarn org.bouncycastle.**
-dontwarn org.openjsse.**
