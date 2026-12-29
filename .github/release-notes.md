## Gizli sekmelerde Tor

- **İsteğe bağlı Tor:** Gizli ana sayfadaki anahtarla ya da Reflex ayarlarından açın. Gizli sekmeleriniz Tor ağından geçer, siteler IP adresinizi görmez. Normal sekmeler etkilenmez.
- **Tor yoksa sayfa da yok:** Bağlantı kurulana kadar gizli sayfa açılmaz. Tor koparsa istekler doğrudan gitmez, durur.
- **Engelli ağlar için köprüler:** Doğrudan bağlanamazsa kendiliğinden Snowflake köprüsünü dener. İsterseniz kendi köprülerinizi (obfs4, WebTunnel) ekleyebilirsiniz.
- **VPN ile birlikte:** VPN açıksa Tor onun içinden bağlanır.
- **Yeni Tor devresi:** Menüden tek dokunuşla siteler sizi başka bir adresten görür. Her site zaten ayrı bir devre kullanır.
- **Bilmeniz gerekenler:** Tor sayfaları yavaşlatır, bazı siteler Tor'u engeller. IP adresinizi gizler ama Tor Browser kadar anonimlik sağlamaz. Köprü desteği uygulamayı yaklaşık 10 MB büyütür.
