<div align="center">

# Music Player Android

**Сучасний Android-плеєр на Jetpack Compose та Media3 з підтримкою YouTube / YouTube Music, SoundCloud, інтернет-радіо, локальних файлів та власного ASP.NET Core 8 бекенду.**

[![Android](https://img.shields.io/badge/Android-8.0%2B%20(API%2026)-3DDC84?logo=android&logoColor=white)](https://developer.android.com)
[![Kotlin](https://img.shields.io/badge/Kotlin-1.9.23-7F52FF?logo=kotlin&logoColor=white)](https://kotlinlang.org)
[![Jetpack Compose](https://img.shields.io/badge/Jetpack%20Compose-BOM%202024.05-4285F4?logo=jetpackcompose&logoColor=white)](https://developer.android.com/compose)
[![Media3](https://img.shields.io/badge/Media3-1.3.1-FF6F00?logo=android&logoColor=white)](https://developer.android.com/media/media3)
[![.NET](https://img.shields.io/badge/.NET-8.0-512BD4?logo=dotnet&logoColor=white)](https://dotnet.microsoft.com)
[![PostgreSQL](https://img.shields.io/badge/PostgreSQL-16-4169E1?logo=postgresql&logoColor=white)](https://www.postgresql.org)
[![Redis](https://img.shields.io/badge/Redis-7-DC382D?logo=redis&logoColor=white)](https://redis.io)

</div>

---

## Демо

<div align="center">
  <img src="docs/media/demo.gif" alt="Music Player Android Demo" width="290" />
  <br />
  <sub>Головна стрічка → Добірки й жанри → Профіль і теми → Миттєве перемикання на бежеву тему з автоконтрастом → Жива HSV-палітра • <a href="docs/media/demo.mp4">Відео MP4 (480×1066)</a></sub>
</div>

### Скріншоти

<div align="center">

| Головна (Темна) | Добірки та жанри | Бежева (Автоконтраст) | HSV-палітра |
| :---: | :---: | :---: | :---: |
| <img src="docs/media/home.png" alt="Home dark theme" width="190" /> | <img src="docs/media/curated.png" alt="Curated playlists and genres" width="190" /> | <img src="docs/media/beige_home.png" alt="Beige light theme with auto-contrast" width="190" /> | <img src="docs/media/palette.png" alt="Live HSV theme color picker" width="190" /> |

</div>

---

## Як усе працює під капотом

### 1. Аудіо-пайплайн та відтворення (`Media3 ExoPlayer`)
Плеєр працює через `MusicPlayerService` (`MediaSessionService`), що забезпечує фонове відтворення, медіа-сповіщення та керування з екрана блокування чи Bluetooth-гарнітури. Перед стартом потоку кожен запит проходить через `ResolvingDataSource`:
1. **Локальна / офлайн перевірка** — якщо трек збережено в `filesDir/offline_tracks` або знайдено шлях у Room (`CachedTrackDao`), відтворення йде напряму з пристрою без мережі.
2. **YouTube / YouTube Music** — поточний URL аудіопотоку резолвиться через `YouTubeExtractorService` (NewPipeExtractor) і кешується за незмінним ключем `youtube_<videoId>`, щоб токенізовані посилання CDN не ламали кеш.
3. **SoundCloud / Інтернет-радіо / Прямі потоки** — відтворюються через `SimpleCache` + `DefaultHttpDataSource` із резервним механізмом повторного резолву при протуханні CDN-посилання (HTTP 403/410).

### 2. Офлайн-сховище та кешування
Тимчасовий кеш і постійні завантаження розділені, щоб очищення кешу не видаляло скачану користувачем музику:
- **Android (клієнт)**:
  - `TrackDownloadManager` зберігає завантажені треки у `filesDir/offline_tracks` або системну папку `Music` (через `MediaStore` на Android 10+) із чанковим завантаженням.
  - `AudioCacheManager` керує дисковим буфером стрімінгу `SimpleCache` (`cacheDir/media_cache`).
  - `Coil` кешує обкладинки треків окремо (`cacheDir/image_cache`).
- **Backend (`Redis Cache`)**:
  - **YouTube**: пошук — 10 хв, метадані — 1 год, URL аудіопотоку — 4 год.
  - **SoundCloud**: пошук — 5 хв, метадані треку — 30 хв.
  - **Інтернет-радіо (Radio Browser)**: популярні/пошук — 10 хв, метадані станцій — 24 год.

### 3. Авторизація, БД та синхронізація
- **Мережа і безпека**: `Retrofit` + `OkHttp` з JWT-авторизацією (`TokenRefreshAuthenticator` автоматично оновлює access-токен) і шифрованим зберіганням сесії через `EncryptedSharedPreferences`.
- **Локальна БД (`Room`)**: зберігає улюблені треки (`FavoriteTrackDao`), локальні плейлісти (`LocalPlaylistDao`), кешовані/офлайн треки (`CachedTrackDao`) та історію відтворення (`PlayHistoryDao` з останньою позицією треку).

### 4. Додаткові можливості
- **Тексти пісень** — пошук та синхронізований показ LRC через сервіс **LRCLIB** (`LyricsService` + `LrcParser`).
- **Обробка звуку** — апаратний 5-смуговий `Equalizer`, `BassBoost` та `LoudnessEnhancer` (`AudioEffectsManager`), прив'язані до аудіо-сесії `ExoPlayer`.
- **Пошук і статистика** — єдиний багатомовний пошук (`UA / EN`), історія пошукових запитів, аналітика прослуховувань і таймер сну.

---

## Архітектура

```mermaid
flowchart LR
    subgraph Android["Android App (Kotlin + Compose)"]
        UI["Jetpack Compose UI"]
        VM["MainPlayerViewModel"]
        RES["ResolvingDataSource"]
        M3["Media3 ExoPlayer & SimpleCache"]
        DB["Room (Favorites, Playlists, History, Cache)"]
    end

    subgraph Backend["ASP.NET Core 8 API"]
        API["REST Controllers + JWT Auth"]
        SRC["YouTube / SoundCloud / Radio Services"]
    end

    subgraph Storage["Infrastructure"]
        PG[("PostgreSQL 16")]
        RD[("Redis 7 Cache")]
    end

    UI --> VM
    VM --> M3
    RES --> M3
    VM --> DB
    RES -->|Offline fallback| DB
    VM -->|Retrofit + OkHttp| API
    API --> PG
    API --> RD
    API --> SRC
```

---

## Технологічний стек

| Шар | Технології |
| --- | --- |
| **Android UI** | Kotlin `1.9.23`, Jetpack Compose (`BOM 2024.05.00`), Material 3, Coil `2.6.0` |
| **Аудіо та дані** | Media3 ExoPlayer & Session `1.3.1`, Room `2.6.1`, Coroutines `1.8.1`, Security Crypto `1.1.0-alpha06` |
| **Мережа** | Retrofit `2.11.0`, OkHttp `4.12.0`, Kotlinx Serialization `1.6.3` |
| **Backend** | ASP.NET Core `.NET 8.0`, Entity Framework Core `8.0.13`, JWT Bearer `8.0.13`, YoutubeExplode `6.6.2` |
| **Інфраструктура** | PostgreSQL `16` (`Npgsql 8.0.11`), Redis `7` (`StackExchangeRedis`), Docker Compose, Nginx |

---

## Структура проєкту

```text
music-player-android/
├── android/                  # Android-застосунок (Gradle, Kotlin, Compose)
├── backend/
│   ├── MusicPlayer.Api/      # ASP.NET Core 8 Web API
│   └── MusicPlayer.Api.Tests/# Unit та інтеграційні тести API
├── docs/
│   ├── media/                # Демо GIF/MP4 та скріншоти для README
│   ├── ANDROID_INTEGRATION.md
│   ├── API.md
│   └── ARCHITECTURE.md
├── docker-compose.yml        # PostgreSQL + Redis + API
└── nginx_musicplayer.conf    # Reverse proxy конфіг для деплою
```

---

## Швидкий старт

### 1. Запуск бекенду локально

1. Підніміть PostgreSQL 16 та Redis 7:
   ```powershell
   docker compose up -d
   ```
2. Створіть локальний конфіг із прикладу:
   ```powershell
   Copy-Item backend/MusicPlayer.Api/appsettings.Development.example.json backend/MusicPlayer.Api/appsettings.Development.json
   ```
   *(Для SoundCloud заповніть `SoundCloud:ClientId` та `SoundCloud:ClientSecret` у `appsettings.Development.json`.)*
3. Застосуйте міграції EF Core та запустіть API:
   ```powershell
   dotnet ef database update --project backend/MusicPlayer.Api
   dotnet run --project backend/MusicPlayer.Api
   ```

Локальні адреси:
- **API Base URL**: `http://localhost:5116/api`
- **Health check**: `http://localhost:5116/api/health`
- **PostgreSQL**: `localhost:5432` | **Redis**: `localhost:6379`

### 2. Збірка та тести Android-застосунку

Вимоги: Android Studio (JDK 17), Android SDK 34 (`minSdk = 26`).

```powershell
cd android
.\gradlew.bat :app:testDebugUnitTest :app:assembleDebug
```

Або відкрийте папку `android/` в Android Studio та запустіть конфігурацію `app`.

---

<details>
<summary><strong>Основні API-ендпоінти</strong> (натисніть, щоб розгорнути)</summary>

#### YouTube
- `GET /api/youtube/search?q=rock&limit=20`
- `GET /api/youtube/tracks/{id}`
- `GET /api/youtube/tracks/{id}/stream` *(кешується в Redis)*

#### SoundCloud
- `GET /api/soundcloud/search?q=lofi&limit=20`
- `GET /api/soundcloud/tracks/{id}`
- `GET /api/soundcloud/tracks/{id}/stream`

#### Internet Radio
- `GET /api/radio/popular?limit=20`
- `GET /api/radio/search?q=rock&countryCode=UA&genre=news&limit=20`
- `GET /api/radio/by-country/UA?limit=20`
- `GET /api/radio/by-genre/jazz?limit=20`

#### Авторизація, плейлісти та статистика
- `POST /api/auth/register`, `POST /api/auth/login`, `POST /api/auth/refresh`
- `GET/POST /api/playlists`, `GET/POST /api/favorites`, `GET /api/stats`

Повна документація API — у [docs/API.md](docs/API.md).

</details>

---

## Команда

| Учасник | Роль |
| --- | --- |
| **Ivan** | Backend & Data |
| **Maksym** | Android Core & Audio Engine |
| **Bohdan** | Android UI, Design & QA |
