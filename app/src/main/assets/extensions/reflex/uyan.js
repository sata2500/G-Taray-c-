/*
 * Uyandırma: uygulama açılır açılmaz yalnızca bu adrese bir istek yapar (EngineWake.kt). Motor, vekil dinleyicisi olan
 * parçaları pencere beklemeden başlatır; böylece engelleyici ilk sayfa istenmeden hazırlanır. Kural başka hiçbir isteği
 * görmez; istek telefonun kendisine yönlendirilir. ".onion" adları DNS'e hiç sorulmadığı için istek dışarı çıkmaz.
 */
"use strict";
browser.proxy?.onRequest.addListener(
    ( ) => ({ type: "socks", host: "127.0.0.1", port: 61999, proxyDNS: true }),
    { urls: [ "http://gtuyan.onion/*" ] }
);
