package dev.garbage.max.cmp

/** Context mapping supported by the Google adapter. The placement must include that adapter. */
public fun MaxPlacement.withGoogleContentMapping(
    contentUrl: String? = null,
    neighboringContentUrls: List<String> = emptyList(),
): MaxPlacement {
    require(contentUrl == null || contentUrl.isNotBlank())
    require(neighboringContentUrls.none { it.isBlank() })
    val extras = localExtras.toMutableMap()
    if (contentUrl == null) extras.remove("google_content_url")
    else extras["google_content_url"] = MaxLocalExtra.Text(contentUrl)
    if (neighboringContentUrls.isEmpty()) extras.remove("google_neighbouring_content_url_strings")
    else extras["google_neighbouring_content_url_strings"] = MaxLocalExtra.TextList(neighboringContentUrls.toList())
    return copy(localExtras = extras.toMap())
}

internal fun Map<String, MaxLocalExtra>.snapshot(): Map<String, MaxLocalExtra> =
    mapValues { (_, extra) -> if (extra is MaxLocalExtra.TextList) extra.copy(values = extra.values.toList()) else extra }
