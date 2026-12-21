-optimizationpasses 3
-dontusemixedcaseclassnames
-dontskipnonpubliclibraryclasses
-verbose

-keepclasseswithmembernames class * {
    native <methods>;
}

-keep class org.hologram.messenger.tdlib.** { *; }
-keep class org.hologram.messenger.net.** { *; }
-keep class org.hologram.messenger.adapter.BubbleColumn { public <init>(android.content.Context); public <init>(android.content.Context, android.util.AttributeSet); public <init>(android.content.Context, android.util.AttributeSet, int); }
