package dev.garbage.max.cmp.nativead

/** A platform-independent family; custom resolvers supply the face matching each supported weight. */
public interface MaxNativeFontFamily {
    public val system: MaxNativeSystemFont get() = MaxNativeSystemFont.Default
    public fun face(weight: MaxNativeFontWeight): MaxNativeFont? = null
}

/** Generic font families resolved by each platform without supplying custom font files. */
public enum class MaxNativeSystemFont : MaxNativeFontFamily {
    Default, SansSerif, Serif, Monospace;
    override val system: MaxNativeSystemFont get() = this
}
