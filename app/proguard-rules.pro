-optimizationpasses 3
-dontusemixedcaseclassnames
-dontskipnonpubliclibraryclasses
-verbose

-keepclasseswithmembernames class * {
    native <methods>;
}

-keep class org.hologram.messenger.tdlib.** { *; }
-keep class org.hologram.messenger.net.** { *; }
