# Keep gomobile libXray bindings
-keep class libXray.** { *; }
-keep interface libXray.** { *; }
-dontwarn libXray.**

# Keep kotlinx.serialization generated serializers and @Serializable models
-keepattributes *Annotation*, InnerClasses, Signature, Exceptions
-keep class kotlinx.serialization.** { *; }
-dontwarn kotlinx.serialization.**
-keepclassmembers class com.gapp.proxy.core.model.** {
    *** Companion;
    kotlinx.serialization.KSerializer serializer(...);
}
-keepclasseswithmembers class com.gapp.proxy.core.model.** {
    kotlinx.serialization.KSerializer serializer(...);
}
-keep,includedescriptorclasses class com.gapp.proxy.core.model.**$$serializer { *; }
