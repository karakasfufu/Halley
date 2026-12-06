package com.halley.mobile

import java.net.SocketTimeoutException
import java.net.UnknownHostException
import javax.net.ssl.SSLException

/** Converts technical failures into short Turkish messages and strips anything secret-looking. */
object UserMessages {
    private val secretPatterns = listOf(
        Regex("sk-[A-Za-z0-9_\\-*.]{6,}"),
        Regex("(?i)bearer\\s+[A-Za-z0-9_\\-.]+"),
        Regex("(?i)(api[_-]?key|authorization)[\"'=: ]+[A-Za-z0-9_\\-.]{6,}")
    )

    /** Removes API keys/tokens from text before it is logged, stored or shown. */
    fun redact(text: String?): String {
        var value = text.orEmpty()
        secretPatterns.forEach { value = it.replace(value, "[gizli]") }
        return value.take(400)
    }

    fun forException(error: Throwable?): String = when (error) {
        null -> "Bilinmeyen hata"
        is UnknownHostException -> "İnternet bağlantısı yok veya sunucuya ulaşılamıyor."
        is SocketTimeoutException -> "Sunucu zamanında yanıt vermedi; daha sonra tekrar denenecek."
        is SSLException -> "Güvenli bağlantı kurulamadı; ağ ayarlarını kontrol et."
        is RateLimitedException -> "Yahoo geçici istek sınırına ulaşıldı; tarama biraz sonra kaldığı yerden sürer."
        is SymbolUnavailableException -> "Bu hisse için fiyat verisi bulunamadı (işlem görmüyor olabilir)."
        is java.io.IOException -> "Ağ hatası: ${redact(error.message).ifBlank { "bağlantı kesildi" }}"
        else -> redact(error.message).ifBlank { error.javaClass.simpleName }
    }
}
