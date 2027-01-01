package com.gtarayici.browser.autofill

/**
 * İl adları. Motor, klavyesi İngilizce olan birinin yazdığı "Istanbul"u il saymayıp boş veriyor; ad burada Türkçe harf farkı
 * gözetmeden tanınır, hiç gelmediyse posta kodunun ilk iki hanesinden (plaka kodu) bulunur. Saf, test edilebilir.
 */
object Provinces {
    private val NAMES = (
        "Adana,Adıyaman,Afyonkarahisar,Ağrı,Amasya,Ankara,Antalya,Artvin,Aydın,Balıkesir,Bilecik,Bingöl,Bitlis,Bolu,Burdur,Bursa,Çanakkale,Çankırı,Çorum," +
            "Denizli,Diyarbakır,Edirne,Elazığ,Erzincan,Erzurum,Eskişehir,Gaziantep,Giresun,Gümüşhane,Hakkari,Hatay,Isparta,Mersin,İstanbul,İzmir,Kars," +
            "Kastamonu,Kayseri,Kırklareli,Kırşehir,Kocaeli,Konya,Kütahya,Malatya,Manisa,Kahramanmaraş,Mardin,Muğla,Muş,Nevşehir,Niğde,Ordu,Rize,Sakarya," +
            "Samsun,Siirt,Sinop,Sivas,Tekirdağ,Tokat,Trabzon,Tunceli,Şanlıurfa,Uşak,Van,Yozgat,Zonguldak,Aksaray,Bayburt,Karaman,Kırıkkale,Batman,Şırnak," +
            "Bartın,Ardahan,Iğdır,Yalova,Karabük,Kilis,Osmaniye,Düzce"
        ).split(',')

    private val OLD = mapOf("afyon" to "Afyonkarahisar", "icel" to "Mersin", "urfa" to "Şanlıurfa", "maras" to "Kahramanmaraş", "antep" to "Gaziantep", "izmit" to "Kocaeli", "adapazari" to "Sakarya")

    private val BY_PLAIN = NAMES.associateBy(::plain)

    /** Karşılaştırma için: küçük harf, Türkçe harfler İngilizce karşılığıyla, yalnızca harf ve rakam. */
    fun plain(text: String): String = buildString {
        for (c in text.trim()) {
            when (c) {
                'ı', 'I', 'İ', 'î', 'Î' -> append('i')
                'ş', 'Ş' -> append('s')
                'ğ', 'Ğ' -> append('g')
                'ç', 'Ç' -> append('c')
                'ö', 'Ö' -> append('o')
                'ü', 'Ü', 'û', 'Û' -> append('u')
                'â', 'Â' -> append('a')
                else -> if (c.isLetterOrDigit()) append(c.lowercaseChar())
            }
        }
    }

    /** "ISTANBUL", "istanbul ", "Istanbul ili" → "İstanbul"; il değilse null. */
    fun named(text: String): String? = plain(text).let { BY_PLAIN[it] ?: OLD[it] ?: BY_PLAIN[it.removeSuffix("ili")] }

    fun byPostalCode(code: String): String? {
        val digits = code.filter { it in '0'..'9' }
        if (digits.length != 5) return null
        return NAMES.getOrNull(digits.take(2).toInt() - 1)
    }

    /** Türkiye'deki adresin ilini düzeltir ya da tamamlar. [typed]: sayfadaki il kutusunda görülen değer. */
    fun complete(address: SavedAddress, typed: String = ""): SavedAddress {
        if (address.country.isNotBlank() && address.country != "TR") return address
        val region = named(address.region)
            ?: address.region.ifBlank { named(typed) ?: byPostalCode(address.postalCode) ?: named(address.city).orEmpty() }
        return address.copy(region = region)
    }
}
