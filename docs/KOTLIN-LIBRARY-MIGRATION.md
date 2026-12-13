# Kotlin-first: отбор зависимостей и план миграции My iCSee
Дата: 14.12.2026. Статус: исследование / кандидаты, не разрешение на массовое внедрение. Базовый main 1c1228def07831aba61454fd4c3bd4c4084f3374; первая аппаратная сборка 1fca39abd8c27bbb9a8151e7c8b60c5f908544c0, CI 49174941668 успешно сформировал APK. Не менять эту ветку и тестовый артефакт. Не собирать APK при каждой задаче.
## 1. Исходная архитектура и ограничения
Android 11+ (minSdk 30), compile/target 35; AGP 8.7.3, Gradle 8.9, JDK 17, Kotlin 2.0.21, Compose BOM 2024.12.01, Activity 1.9.3, Media3 1.4.1, coroutines 1.9.0, Guava 33.7.2-android strict. По журналу 49174432232 Lifecycle 2.8.3 уже разрешается транзитивно. Runtime OSV 91 координата, 0 совпадений; это не гарантия отсутствия уязвимостей. Не отменять strict Guava и сетевую политику. Модули app/core сохранять до появления объективной необходимости разделения. Kotlin-first, а не Kotlin-only: стабильные Java API через адаптеры. Не изменять протоколы и технологический стек одновременно. Без обязательного сервера, рекламы, облака, аналитики, Google Play Services.
## 2. Порядок зависимостей
| Приоритет | Артефакт / библиотека | Решение / кандидат | Применение |
|---|---|---|---|
| P0 | kotlinx-coroutines-android | 1.9.0 уже есть | Отмена, жизненный цикл |
| P0 | kotlinx-coroutines-test | 1.9.0 кандидат, согласован с runtime | Детерминированные тесты отмены |
| P0 | androidx.lifecycle:lifecycle-runtime-compose | 2.8.3 кандидат, согласован с графом | collectAsStateWithLifecycle |
| P0 | androidx.lifecycle:lifecycle-viewmodel-compose / viewmodel-ktx | 2.8.3 кандидат | UI state, ViewModel |
| P0 | kotlin-test-junit | 2.0.21 кандидат | Сохранить JUnit4 и 36 standalone программ |
| P1 | kotlinx-serialization-json | 1.7.3 кандидат (собрана на Kotlin 2.0.20); plugin Kotlin 2.0.21 | DTO, JsonObject, не потерять неизвестные DVRIP поля |
| P1 | com.squareup.okio:okio | 3.9.1 кандидат | Ограниченный буфер поверх уже одобренного Socket, файлы |
| P1 | androidx.datastore:datastore-preferences | Подобрать совместимую 1.1.x | Только неконфиденциальные настройки |
| P1 | androidx.navigation:navigation-compose | Подобрать совместимую 2.8.x | Маршруты с UUID, без адресов и паролей |
| P1 | Compose animation, UI test | По существующему BOM | Доступность, UI |
| P1 | Turbine, MockWebServer | Подбор по Kotlin/Coroutines/OkHttp; только test | Flow, локальные HTTP fixtures |
| P1 | LeakCanary, Perfetto | debug / внешние инструменты | Измерения утечек/нагрузки, локальные логи |
| P2 | Coil | Сравнить 2.x/3.x, без сетевого загрузчика | Только разрешенные кадры, memory-only, не дублировать Bitmap cache |
| P2 | Paging, Room | При росте истории и наличии подтвержденного API страниц | Текущие 256 записей не оправдывают обязательную БД |
| P2 | SQLCipher | Только если нужна БД с чувствительными данными | Ключ через Keystore; проверить лицензию, ABI, 16K pages |
| P2 | Biometric | Подобрать stable совместимую | Опциональный app lock, не заменить шифрование |
| P2 | Media3 Transformer/Muxer | Одна согласованная версия Media3 | После XM demux, не вместо него; без повторного кодирования где возможно |
| P2 | Baseline Profile, Macrobenchmark, Microbenchmark, JankStats | Подбор совместимых версий | Измерения на устройствах; не обещать проценты ускорения |
| P2 | Detekt, ktlint, Kover, Kotest property | Отдельный build/test scope | Анализ, покрытие и генеративные тесты |
| P3 | LiteRT или ONNX Runtime | Один опциональный модуль | Только если встроенного ИИ камеры недостаточно; модели с проверенной лицензией |
| P3 | Rust/JNI, OpenCV, LibVLC | Не включать по умолчанию | Только по измерениям или доказанной несовместимости |
Версии-кандидаты не установлены, не проверены компилятором и OSV. Не подключать все сразу. Koin/Arrow/Lottie/ConstraintLayout/отдельный графический движок не обязательны: ручная DI, sealed errors и Compose animation достаточно. java.time оставить. Не вводить одновременно Okio и kotlinx-io, Ktor и второй независимый HTTP-стек.
## 3. Проверенные upstream-кандидаты (точные срезы)
### RTSP Client Android
https://github.com/alexeyvasilyev/rtsp-client-android/tree/f1015772e9874d94b34afa4ca1428016609544de
Apache-2.0. README: H264/H265/AV1, AAC/G711/Opus, TCP/UDP, MediaCodec, API24+. Двусторонняя связь только планируется upstream. Реальный RtspClient.java — Java, виджеты Kotlin; не pure Kotlin. build.gradle: Kotlin 2.4.21, AGP 9.5.3, compileSdk37, версия исходников 7.3.0; library-client-rtsp/build.gradle тянет Media3 1.11.1, camera-core, jcodec. Не подключать целиком к старому стеку. README и Builder подтверждают возможность передать connected Socket; RtspProcessor.kt открывает сокеты через NetUtils и имеет чувствительные debug-строки. Отказаться от прямых виджетов. POC: TCP-only, socket из CameraSocketFactory, проверка всех URI Content-Base/control и отсутствие новых соединений/redirect, credentials только отдельно, отключить debug и исключения с секретами, ограничить размеры SDP/RTP/NAL и время. Изучить старые теги и транзитивный граф; если нет совместимого артефакта, изолированный source-port только нужных классов с LICENSE/NOTICE. Не обещать поддержку без тестов. Не добавлять JitPack глобально.
### RTSP Native / RTSPKit
https://github.com/stekrdzavac/rtsp-native/tree/89dee2c3746cda6f822337c8154592b20bd6756d
Apache-2.0; pre-1.0, исходники 0.1.0, Kotlin 2.3.0, AGP 9.2.1, coroutines 1.10.1. README: H264/H265, AAC/G711/L16, TCP/UDP, MediaCodec, AudioTrack, statistics StateFlow, MP4. Отдельные rtspsignaling, rtsptransport, h265depacketizer, h264depacketizer, clocksync. Собственные сокеты и автоматический reconnect; совместимость LAN guard не доказана. Не использовать mavenLocal для релизной сборки. Исследовать отдельные pure Kotlin depacketizer и clock компоненты; встроенная авторизация и повторные подключения не заменяют нашу политику.
### ONVIF Camera Kotlin
https://github.com/sproctor/ONVIF-Camera-Kotlin/tree/1325aa4a4974ab165e9e983919e90ee1d3e24b21
MIT; исходники 3.0.0-alpha03; Kotlin 2.5.0, AGP9.4.1, compileSdk37.1, Ktor3.6.2, xmlutil1.0.2.1. API suspend и Flow discovery, передача своего HttpClient. Maven Central com.seanproctor:onvifcamera. Discovery рекламирует несколько endpoints и делает retransmission, что требует отдельного аудита относительно текущего sender/subnet/port guard. Демо ffmpeg не импортировать. Сравнить stable 2.x по POM/metadata/исходникам, проверить набор PTZ функций; не заменять целиком строгий OnvifMediaCodec и WSSE. HTTP client injected не гарантирует безопасность discovery UDP. Только адаптер после тестов network binding, запрета redirect, проверки TLS, bounded XML/HTTP и отмены.
### Media3
https://developer.android.com/media/media3/exoplayer/rtsp
Оставить проверенный baseline. Поддержка H265 в стандартных контейнерах не равна RTSP HEVC; для RTSP H264 основной. Выбор движка по подтвержденному codec/profile, никогда не запускать оба для одной линзы и не делать автоповтор после ошибки авторизации. H265 в архиве через уже существующий MediaCodec.
## 4. Переход по задачам (Codex)
K01: добавить явные Lifecycle-зависимости, coroutines-test, kotlin-test-junit на совместимых версиях в отдельной ветке. Проверить графы release/debug, test classes, OSV и AAR metadata. Не менять runtime поведение.
K02: HomeViewModel + immutable UI state и repository; события через StateFlow, UI collectAsStateWithLifecycle; секреты не в SavedStateHandle/UI/logs. Тесты отмены, переключения профилей и stale callback.
K03: Kotlin-адаптеры CameraSession/CameraPlayer/CameraControl/ArchiveReader; один owner на операцию. Перенести простые Java CameraGridPolicy/CameraStreamPolicy/CameraProfile только по одному классу с существующими JUnit fixtures. Не менять persistent schema.
K04: suspend-обертки над OnvifMediaClient/DvripLightingClient, close-on-cancel с bounded dispatcher и ожиданием завершения worker перед освобождением lease. Не считать withContext(IO) достаточной отменой. Сохранить 205 lockout, readback, strict lengths, отсутствие повторов.
K05: изолированный POC Okio и serialization; неизвестные JSON поля сохранять, типы bool/int/string не смешивать, duplicate/trailing/malformed input и лимиты; не допускать неявного преобразования wire types. Прежние парсеры оставить до differential tests.
K06: POC ONVIF library с fake HTTP/WS-Discovery fixtures; доказать отсутствие DNS/redirect/foreign subnet и утечки secrets. При провале оставить собственный transport.
K07: unified CameraPlayer state/metrics; существующий Media3 adapter, не менять hardware behavior.
K08: H265 RTSP source-port/совместимый артефакт; тесты RTP FU/AP, неверные длины, потеря пакета, keyframe/reconfigure, отмена, G711, два независимых источника. Проверка bound sockets и запрета неподтвержденного codec fallback.
K09: поэтапный Compose player, secure SurfaceView AndroidView, доступность, Navigation. Не держать Activity/Surface в ViewModel. Сохранить PiP и управление камерой.
K10: DataStore appearance/settings, не переносить vault plaintext; архив LazyColumn и memory-only thumbnails; Room/Paging только по результатам измерений и реальным требованиям.
K11: Macrobenchmark, Baseline Profiles, LeakCanary и измерения T20; сравнить time-to-first-frame, median/p95 frame time, PSS, CPU, энергопотребление, 10 циклов отмены. Никаких обещаний экономии до замеров.
K12: dependency verification checksums, lockfiles, SBOM, runtime OSV для обоих вариантов, detekt/ktlint/Kover и fuzz corpus с обезличенными синтетическими пакетами. Не генерировать доверенные checksum из непроверенного скачивания.
K13: опциональные LiteRT/ONNX, Rust только после профилирования. Протоколы и JNI ABI проверяются differential tests; по умолчанию выключены.
## 5. Допуск каждого блока
Отдельная ветка и атомарный PR/коммит; RED/GREEN тесты, 36 существующих core entry points, Android unit tests, Lint, metadata, runtime OSV, проверка новых permissions/manifest/SDK и лицензий; сравнение dependency graph/размеров и отмены. Данные устройств не в public repo. Сначала аппаратные результаты первой версии, затем интеграция. Не считать документацию внедрением. APK только по запросу или на согласованной контрольной точке.
## 6. Источники
Точные upstream ссылки в разделе 3. https://developer.android.com/topic/architecture/recommendations ; https://developer.android.com/topic/libraries/architecture/datastore ; https://github.com/Kotlin/kotlinx.serialization/releases/tag/v1.7.3 ; https://central.sonatype.com/artifact/com.squareup.okio/okio-jvm/3.9.1 ; https://github.com/cashapp/turbine ; https://developer.android.com/topic/performance/baselineprofiles . Библиотеки вне трех RTSP/ONVIF срезов рассматриваются по документации/назначению, без полного исходникового и лицензионного аудита конкретных версий.
