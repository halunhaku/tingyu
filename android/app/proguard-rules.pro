# Keep kotlinx.serialization generated serializers.
-keepattributes *Annotation*, InnerClasses
-dontnote kotlinx.serialization.**

-keepclassmembers class kotlinx.serialization.json.** {
    *** Companion;
}
-keepclasseswithmembers class kotlinx.serialization.json.** {
    kotlinx.serialization.KSerializer serializer(...);
}

# Keep @Serializable classes and their generated serializers.
-keep,includedescriptorclasses class com.halunhaku.tingyu.**$$serializer { *; }
-keepclassmembers class com.halunhaku.tingyu.** {
    *** Companion;
}
-keepclasseswithmembers class com.halunhaku.tingyu.** {
    kotlinx.serialization.KSerializer serializer(...);
}
