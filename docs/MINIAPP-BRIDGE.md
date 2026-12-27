# Mini Uygulama Köprüsü (`window.minis`)

Derlemesiz mini uygulamalar (tek dosyalık HTML/JS/CSS) WebView içinde çalışır.
Köprü, **uygulama başına açılan** dar bir veri API'si verir; varsayılan kapalıdır.

## Açma

Görüntüleyicide **Betikler (Code) simgesi → “JS köprüsü (window.minis)” anahtarı**.
Seçim `miniapp_bridge` tercih dosyasında uygulama id'si başına saklanır.

## Kullanım

```js
minis.info()                       // { ok, data: { id, name, version } }
minis.storage.set('tema', 'koyu')  // { ok, data: { saved: 'tema' } }
minis.storage.get('tema')          // { ok, data: { value: 'koyu' } }  (yoksa value: null)
minis.files.list()                 // { ok, data: { files: ['data/not.txt', ...] } }
minis.files.write('data/not.txt', 'merhaba')
minis.files.read('data/not.txt')   // { ok, data: { body } }
minis.files.remove('data/not.txt')
```

Her çağrı `{ ok: true, data }` ya da `{ ok: false, error }` döner.

## Sınırlar (bilinçli)

| Kural | Değer |
|---|---|
| Yöntemler | yalnız yukarıdaki 7 yöntem (`MiniAppBridge.METHODS`) |
| Dosya erişimi | yalnız uygulamanın kendi klasörü — `..` / mutlak yol reddedilir |
| Okuma sınırı | 256 KB |
| Yazma sınırı | 512 KB |
| Kabuk / ağ / route | **yok** — köprü veri API'sidir |

Kod: `src/android/app/src/main/java/com/openminis/app/miniapp/MiniAppBridge.kt`
Test: `src/android/app/src/test/java/com/openminis/app/miniapp/MiniAppBridgeTest.kt`
