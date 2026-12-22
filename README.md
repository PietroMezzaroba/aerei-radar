# Aerei Radar

<a href="https://pietromezzaroba.github.io/aerei-radar/"><img src="https://pietromezzaroba.github.io/aerei-radar/img/copertina.png" alt="Aerei Radar: gli aerei di prova sulla mappa, ognuno col colore della sua quota" width="100%"></a>

**[Pagina del progetto](https://pietromezzaroba.github.io/aerei-radar/)** · **[Scarica l'APK](https://github.com/PietroMezzaroba/aerei-radar/releases/latest)**

App Android: attacchi una RTL-SDR (Blog V4, V3 o compatibile 0bda:2838 / 0bda:2832) alla USB-C del telefono e vedi gli aerei ADS-B sulla mappa. Non usa servizi di tracciamento: tutto quello che mostra arriva dall'antenna.

## Come funziona
- `Receiver.kt` trova la chiavetta, chiede il permesso USB e passa il file descriptor al codice nativo.
- `cpp/core.c` la sintonizza su 1090 MHz a 2,4 MS/s e dà i campioni al decoder di dump1090-fa, con guadagno adattivo. Una volta al secondo produce un'istantanea JSON.
- `RadarMap.kt` disegna aerei, scie ed etichette su MapLibre. Con Internet usa OpenFreeMap (scuro); senza, passa da sola alla mappa inclusa nell'app: Europa con stati, regioni, province italiane con sigla, città, laghi e fiumi.
- `Theme.kt` e `RadarScreen.kt` sono l'interfaccia (Material 3 Expressive): il colore indica sempre la quota, dall'arancio vicino a terra al viola in crociera; il rosso è solo per le emergenze.
- Quando l'app non è visibile la chiavetta viene rilasciata.

## Compilare e installare
Servono JDK 17, SDK Android 37, NDK 27.2.12479018 e CMake.

    JAVA_HOME=/opt/homebrew/opt/openjdk@17/libexec/openjdk.jdk/Contents/Home ./gradlew :app:assembleDebug
    adb install -r app/build/outputs/apk/debug/app-debug.apk

## Prove senza chiavetta
`tests/make_iq.py` genera una registrazione IQ con aerei in posizioni note, `tests/decode_iq.c` la passa al ricevitore dell'app (`cmake -S app/src/main/cpp -B build/host`). `tests/realtime.c` la riproduce in tempo reale e controlla che nessun aereo sparisca. Nella versione debug l'app può riprodurla:

    adb exec-in run-as com.pietro.aereiradar sh -c "cat > files/demo.uc8" < demo.uc8
    adb shell am start -n com.pietro.aereiradar/.MainActivity --es iq /data/data/com.pietro.aereiradar/files/demo.uc8

## Codice di terzi (copiato in app/src/main/cpp)
- dump1090 465e063
- libusb 87a5563
- rtl-sdr-blog 81c394d

Modifiche: `rtlsdr_open_fd()` al posto di `rtlsdr_open()` (Android non permette di enumerare il bus), ricevitore riavviabile in `fifo.c` e `adaptive.c`, orologio monotono in `util.c` (se il telefono corregge l'ora all'indietro la lista degli aerei non si svuota). libusb è LGPL-2.1, librtlsdr e dump1090-fa sono GPL-2.0 o successive: se l'app viene distribuita, va distribuito anche il sorgente.
Mappa offline: `tools/make_map.py` la ricostruisce dai dati Natural Earth e GeoNames. Nei file `offline.json` e `RadarMap.kt` i nomi di sorgenti e livelli non devono coincidere, altrimenti MapLibre va in crash al cambio di mappa.

Registro dell'app (ultimi 256-512 KB): `adb shell run-as com.pietro.aereiradar cat files/radar.log`

Mappe: OpenFreeMap, © OpenMapTiles, © OpenStreetMap. Mappa offline: Natural Earth (pubblico dominio), città GeoNames (CC-BY).

Carattere: Google Sans Flex, SIL Open Font License 1.1 (`licenze/GoogleSansFlex-OFL.txt`), ridotto alle lettere latine.

## Licenza
GPL 2.0 o successiva (`LICENSE`), come dump1090-fa e librtlsdr; libusb è LGPL 2.1.
