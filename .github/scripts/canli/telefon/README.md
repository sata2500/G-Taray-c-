# Gerçek telefonda canlı test

`telefon.py`, `../test.py` adımlarını cihaz köprüsüyle bağlı bir telefonda çalıştırır. `src/Goz.java` telefonda çalışan
küçük bir UiAutomation programıdır: ekran ağacını hızlı verir ve dokunur (`goz.py` onu kullanır). `kos.sh` bir bölümü,
`sira.sh` sıradaki bölümleri art arda çalıştırır; `paket.sh` küçültülmüş debug paketini hazırlar.

Betiklerdeki klasör yolları geliştirme ortamına özeldir; başka yerde kullanırken `kos.sh`, `paket.sh` ve `durum.sh`
içinden değiştirin. Telefonun genel ayarlarını bozan ve kişisel dosyalara dokunan adımlar `telefon.py` içinde engellidir.

## Durum (0.51.0 hazırlığı, ara verildi)

Geçen: address, feed, reading, reader, groups, profiles, private, rotate, accessibility, download_kill, book, text_file,
page_files, onboarding, site_info, permission, password (kaydetme).

Yeni yapıyla yeniden bakılacak: okuma listesinde yazının tamamı, okuma görünümü rengi, akış konuları, renk seçici,
büyük yazıda menü, indirme durum satırı, Türkçe öneriler, kitapta heceleme ve dinleme çubuğu, onay kutusu adları.

Kalan:

    d1 address,feed,reading,reader,groups,accessibility
    b3 download,pause_resume
    b2 detect_video,detect_stream,detect_dash
    a4 links,tabs
    c1 pip,settings,reflex_settings,theme,settings_search,extensions
    c2 adblock,translate,qr,guide,report,page_tools,menu_edit
    c3 backup,password,completion,fast_typing,history_search,undo_after_leaving,process_text,widget

Ayrıca: kasa, arka planda ses, oynatıcı, Reflex, Shorts, Tor, VPN (çoklu dosya içe alma dahil), sanal ekran,
sürüm yapısıyla başarım ölçümü.
