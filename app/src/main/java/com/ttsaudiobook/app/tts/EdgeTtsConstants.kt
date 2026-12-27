package com.ttsaudiobook.app.tts

data class EdgeVoice(
    val shortName: String,
    val friendlyName: String,
    val locale: String,
    val gender: String
)

object EdgeTtsConstants {
    const val BASE_URL = "speech.platform.bing.com/consumer/speech/synthesize/readaloud"
    const val TRUSTED_CLIENT_TOKEN = "6A5AA1D4EAFF4E9FB37E23D68491D6F4"

    const val PRIMARY_WSS_URL =
        "wss://api.msedgeservices.com/tts/cognitiveservices/websocket/v1?Ocp-Apim-Subscription-Key=$TRUSTED_CLIENT_TOKEN"
    const val FALLBACK_WSS_URL =
        "wss://$BASE_URL/edge/v1?TrustedClientToken=$TRUSTED_CLIENT_TOKEN"
    const val WSS_URL = PRIMARY_WSS_URL
    const val VOICE_LIST_URL = "https://$BASE_URL/voices/list?trustedclienttoken=$TRUSTED_CLIENT_TOKEN"

    const val DEFAULT_VOICE = "vi-VN-HoaiMyNeural"

    const val CHROMIUM_FULL_VERSION = "143.0.3650.75"
    const val CHROMIUM_MAJOR_VERSION = "143"
    const val SEC_MS_GEC_VERSION = "2-$CHROMIUM_FULL_VERSION"

    const val USER_AGENT =
        "Mozilla/5.0 (Windows NT 10.0; Win64; x64) AppleWebKit/537.36 " +
            "(KHTML, like Gecko) Chrome/$CHROMIUM_MAJOR_VERSION.0.0.0 Safari/537.36 " +
            "Edg/$CHROMIUM_MAJOR_VERSION.0.0.0"

    val WSS_HEADERS: Map<String, String> = mapOf(
        "Pragma" to "no-cache",
        "Cache-Control" to "no-cache",
        "Origin" to "chrome-extension://jdiccldimpdaibmpdkjnbmckianbfold",
        "User-Agent" to USER_AGENT,
        "Accept-Language" to "en-US,en;q=0.9"
    )

    val VOICE_HEADERS: Map<String, String> = mapOf(
        "Authority" to "speech.platform.bing.com",
        "Sec-CH-UA" to "\" Not;A Brand\";v=\"99\", \"Microsoft Edge\";v=\"$CHROMIUM_MAJOR_VERSION\", \"Chromium\";v=\"$CHROMIUM_MAJOR_VERSION\"",
        "Sec-CH-UA-Mobile" to "?0",
        "Accept" to "*/*",
        "Sec-Fetch-Site" to "none",
        "Sec-Fetch-Mode" to "cors",
        "Sec-Fetch-Dest" to "empty",
        "User-Agent" to USER_AGENT,
        "Accept-Language" to "en-US,en;q=0.9"
    )

    val FALLBACK_VOICES: List<EdgeVoice> = listOf(
        EdgeVoice("vi-VN-HoaiMyNeural", "HoaiMy - Vietnamese (Vietnam)", "vi-VN", "Female"),
        EdgeVoice("vi-VN-NamMinhNeural", "NamMinh - Vietnamese (Vietnam)", "vi-VN", "Male"),
        EdgeVoice("en-US-EmmaMultilingualNeural", "EmmaMultilingual - English (United States)", "en-US", "Female"),
        EdgeVoice("en-US-AndrewMultilingualNeural", "AndrewMultilingual - English (United States)", "en-US", "Male"),
        EdgeVoice("en-US-AriaNeural", "Aria - English (United States)", "en-US", "Female"),
        EdgeVoice("en-US-GuyNeural", "Guy - English (United States)", "en-US", "Male"),
        EdgeVoice("zh-CN-XiaoxiaoNeural", "Xiaoxiao - Chinese (China)", "zh-CN", "Female"),
        EdgeVoice("ja-JP-NanamiNeural", "Nanami - Japanese (Japan)", "ja-JP", "Female")
    )
}
