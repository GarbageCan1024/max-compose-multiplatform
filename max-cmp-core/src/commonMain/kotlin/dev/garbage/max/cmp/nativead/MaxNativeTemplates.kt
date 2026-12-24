package dev.garbage.max.cmp.nativead

/** Packed ARGB colors for the built-in Native layouts. */
public data class MaxNativePalette(
    public val surface: Int,
    public val title: Int,
    public val secondaryText: Int,
    public val actionSurface: Int,
    public val actionText: Int,
) {
    public companion object {
        public val Light: MaxNativePalette = MaxNativePalette(
            0xffffffff.toInt(), 0xff171717.toInt(), 0xff53565d.toInt(), 0xff174ea6.toInt(), 0xffffffff.toInt(),
        )
        public val Dark: MaxNativePalette = MaxNativePalette(
            0xff202124.toInt(), 0xfff8f9fa.toInt(), 0xffbdc1c6.toInt(), 0xffa8c7fa.toInt(), 0xff062e6f.toInt(),
        )
    }
}

/** Built-in Native layouts. Pass a localized ad label and a palette matching the host theme. */
public object MaxNativeTemplates {
    /** A compact layout without a media slot. */
    public fun compact(colors: MaxNativePalette = MaxNativePalette.Light, adLabel: String = "Ad"): MaxNativeAdLayout =
        template(colors, adLabel, media = false, richMetadata = false)

    /** Standard card with a media slot that uses the creative's aspect ratio when available. */
    public fun medium(colors: MaxNativePalette = MaxNativePalette.Light, adLabel: String = "Ad"): MaxNativeAdLayout =
        template(colors, adLabel, media = true, richMetadata = false)

    /** Spacious feed card with media, a larger icon and an optional star rating. */
    public fun feedCard(colors: MaxNativePalette = MaxNativePalette.Light, adLabel: String = "Ad"): MaxNativeAdLayout =
        template(colors, adLabel, media = true, richMetadata = true)

    private fun template(colors: MaxNativePalette, adLabel: String, media: Boolean, richMetadata: Boolean): MaxNativeAdLayout =
        maxNativeAdLayout(
            gapDp = if (richMetadata) 12 else 8,
            box = MaxNativeBox(paddingDp = if (richMetadata) 16 else 12, backgroundColor = colors.surface,
                clip = MaxNativeClip.Rounded(12)),
        ) {
            row(verticalAlignment = MaxNativeAlignment.Center, gapDp = 8) {
                attribution(adLabel, box = MaxNativeBox(weight = 1).wrapContentHeight(),
                    textStyle = MaxNativeTextStyle(11, colors.secondaryText, bold = true))
                asset(MaxNativeAsset.PrivacyOptions)
            }
            if (media) asset(MaxNativeAsset.Media, box = MaxNativeBox(clip = MaxNativeClip.Rounded(8)))
            row(verticalAlignment = MaxNativeAlignment.Center, gapDp = 8) {
                val iconSize = if (richMetadata) 48 else 40
                asset(MaxNativeAsset.Icon, heightDp = iconSize,
                    box = MaxNativeBox(widthDp = iconSize, clip = MaxNativeClip.Circle))
                column(gapDp = 4) {
                    asset(MaxNativeAsset.Title, box = MaxNativeBox().wrapContentHeight(), textStyle = MaxNativeTextStyle(16, colors.title, bold = true, maxLines = 2))
                    asset(MaxNativeAsset.Advertiser, box = MaxNativeBox().wrapContentHeight(), textStyle = MaxNativeTextStyle(12, colors.secondaryText))
                }
            }
            asset(MaxNativeAsset.Body, box = MaxNativeBox().wrapContentHeight(), textStyle = MaxNativeTextStyle(14, colors.secondaryText, maxLines = 2))
            if (richMetadata) asset(MaxNativeAsset.StarRating)
            asset(MaxNativeAsset.CallToAction, MaxNativeSlotStyle(alignment = MaxNativeAlignment.Center),
                box = MaxNativeBox(backgroundColor = colors.actionSurface, cornerRadiusDp = 8).wrapContentHeight()
                    .padding(MaxNativeSpacing(12f, 10f, 12f, 10f)),
                textStyle = MaxNativeTextStyle(14, colors.actionText, bold = true))
        }
}
