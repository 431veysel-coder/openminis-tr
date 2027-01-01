package com.openminis.app.git

/**
 * [T-git-panel-hardening] Git remote URL'lerinde kimlik bilgisi olabilir
 * (`https://user:ghp_xxx@github.com/org/repo.git`). Bu yardımcı, kullanıcıya
 * ve ajana gösterilen her yerde URL'yi **kimlik bilgisiz** biçime çevirir.
 *
 * Saf fonksiyonlar (Android'siz test edilebilir). [GitPanelState.displayRemote]
 * bu mantığı kullanır; ajan aracı ve olası günlük çıktıları da aynı yolu izler.
 */
object GitMask {

    /** URL içinde kullanıcı adı/parola/token parçası var mı? */
    fun hasCredentials(url: String?): Boolean {
        val raw = url?.trim().orEmpty()
        if (raw.isEmpty()) return false
        // scp-benzeri biçim: user@host:path → kullanıcı adı (parola yok) güvenli.
        if (raw.startsWith("git@") && raw.contains(':') && !raw.contains("://")) return false
        val authority = when {
            raw.contains("://") -> raw.substringAfter("://").substringBefore('/')
            else -> return false
        }
        return authority.contains('@')
    }

    /**
     * Görüntü biçimi: `https://github.com/o/r.git` → `github.com/o/r`;
     * `git@github.com:o/r.git` → `github.com/o/r`. Kimlik bilgisi atılır.
     */
    fun displayRemote(url: String?): String? {
        val raw = url?.trim().orEmpty()
        if (raw.isBlank()) return null
        val noScheme = raw.substringAfter("://")
        val noUser = noScheme.substringAfterLast('@')
        val host = noUser.substringBefore(':')
        val rest = noUser.substringAfter(':', "")
        val body = if (rest.isNotEmpty()) "$host/$rest" else host
        return body.removeSuffix("/").removeSuffix(".git").ifBlank { null }
    }

    /**
     * Kimlik bilgisi dışında hiçbir şeyi değiştirmeyen maske:
     * `https://user:token@host/x` → `https://<gizli>@host/x` (ajana/denetim
     * kaydına giden biçim). Bilgi yoksa URL aynen döner.
     */
    fun maskRemoteUrl(url: String?): String? {
        val raw = url?.trim().orEmpty()
        if (raw.isEmpty()) return null
        if (!raw.contains("://")) return raw
        val scheme = raw.substringBefore("://")
        val rest = raw.substringAfter("://")
        val authority = rest.substringBefore('/')
        val tail = rest.removePrefix(authority)
        if (!authority.contains('@')) return raw
        val host = authority.substringAfterLast('@')
        return "$scheme://***@$host$tail"
    }
}
