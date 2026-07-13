
# Market Data Service

A **Java Spring Boot** application that fetches live cryptocurrency market data from the **OKX Public APIs** and streams it to a browser-based client through REST APIs and WebSockets. The backend acts as a strict proxy — clients never communicate with OKX directly.

---

## How to Run Locally

### Prerequisites

| Tool | Version |
|------|---------|
| Java | 17 or higher |
| Internet | Required (to reach OKX APIs) |

> **No Maven required.** The project uses the **Gradle Wrapper** — everything is included.

### Steps

**1. Clone the repository**
```bash
git clone <repository-url>
cd MarketDataService
```

**2. Build**
```bash
# Windows
.\gradlew.bat build

# Linux / macOS
./gradlew build
```

**3. Run**
```bash
# Windows
.\gradlew.bat bootRun

# Linux / macOS
./gradlew bootRun
```

**4. Open the application**
```
http://localhost:8080
```

### Login Credentials

| Username | Password |
|----------|----------|
| `admin`  | `admin123` |
| `trader` | `trade456` |

---

## Project Structure

```
MarketDataService/
├── src/main/java/com/marketdata/
│   ├── MarketDataServiceApplication.java   ← Spring Boot entry point
│   ├── config/
│   │   ├── AppConfig.java                  ← RestTemplate, ObjectMapper, SSL setup
│   │   ├── SecurityConfig.java             ← Spring Security (no form login, JSON responses)
│   │   └── WebSocketBrokerConfig.java      ← STOMP broker over SockJS
│   ├── controller/
│   │   ├── AuthController.java             ← POST /api/auth/login|logout, GET /status
│   │   ├── MarketController.java           ← GET /api/market/tickers
│   │   └── OrderBookController.java        ← POST subscribe/unsubscribe, GET snapshot
│   ├── dto/
│   │   ├── ApiResponse.java                ← Generic JSON wrapper { code, message, data }
│   │   ├── LoginRequest.java / LoginResponse.java
│   │   ├── TickerDto.java                  ← instId, last, change24h, vol24h
│   │   ├── OrderBookDto.java               ← instId, bids[], asks[], timestamp
│   │   └── OrderBookLevel.java             ← price, size
│   ├── model/
│   │   ├── User.java                       ← Implements UserDetails
│   │   └── OrderBook.java                  ← Thread-safe bid/ask state (ReadWriteLock)
│   ├── security/
│   │   ├── CustomUserDetailsService.java   ← In-memory hardcoded user store
│   │   └── SingleSessionRegistry.java      ← Single-session-per-user enforcement
│   ├── service/
│   │   ├── OkxRestService.java             ← Calls OKX REST /api/v5/market/tickers
│   │   ├── MarketDataService.java          ← 10s cache refresh (@Scheduled)
│   │   ├── OkxWebSocketManager.java        ← OKX WS lifecycle + exponential backoff reconnect
│   │   └── OrderBookService.java           ← Applies snapshots/deltas, triggers broadcast
│   ├── websocket/
│   │   ├── OkxWebSocketClient.java         ← Java-WebSocket client connecting to OKX WSS
│   │   ├── OkxMessageHandler.java          ← Parses OKX books channel frames
│   │   └── ClientBroadcastService.java     ← STOMP broadcast to /topic/orderbook/{instId}
│   └── exception/
│       ├── GlobalExceptionHandler.java     ← @ControllerAdvice: 400/404/405/503/500
│       ├── MarketDataException.java
│       └── SessionConflictException.java
│
├── src/main/resources/
│   ├── application.properties
│   └── static/
│       ├── index.html                      ← SPA shell (3 views)
│       ├── app.js                          ← Vanilla JS: REST calls + STOMP subscription
│       └── style.css                       ← Dark theme UI
│
├── build.gradle
└── README.md
```

---

## API Reference

### REST Endpoints

| Method | URL | Auth | Description |
|--------|-----|------|-------------|
| `POST` | `/api/auth/login` | ❌ | Login with `{"username":"...","password":"..."}` |
| `POST` | `/api/auth/logout` | ✅ | Invalidate current session |
| `GET`  | `/api/auth/status` | ✅ | Returns logged-in username |
| `GET`  | `/api/market/tickers` | ✅ | Top 20 spot pairs (cached, refreshes every 10s) |
| `POST` | `/api/orderbook/subscribe` | ✅ | Start OKX WS subscription `{"instId":"BTC-USDT"}` |
| `POST` | `/api/orderbook/unsubscribe` | ✅ | Stop subscription |
| `GET`  | `/api/orderbook/{instId}` | ✅ | Current order book snapshot |

### WebSocket (STOMP over SockJS)

| Endpoint | Description |
|----------|-------------|
| `ws://localhost:8080/ws` | SockJS handshake |
| `/topic/orderbook/{instId}` | Subscribe for live order book updates |

### OKX Public APIs Used

| Type | Endpoint |
|------|----------|
| REST | `GET https://www.okx.com/api/v5/market/tickers?instType=SPOT` |
| WebSocket | `wss://ws.okx.com:8443/ws/v5/public` — channel: `books` |

---

## Single Session Enforcement

Each user is allowed only one active session at a time. This is enforced by a `SingleSessionRegistry` component that maintains a map of `username → HttpSession`. When a user logs in, the registry checks whether an active session already exists for that username. If one is found, it is immediately invalidated before the new session is registered — effectively kicking out any previously logged-in instance of that user. Spring's `HttpSessionDestroyedEvent` is used to automatically clean up the map when a session expires or is logged out normally. As a result, if the same user logs in from a second browser or device, the first session becomes invalid and receives a `401 Unauthorized` on its next request.

---

## Architecture

```
                    ┌──────────────────────────────┐
                    │        Browser (SPA)          │
                    │  Login / Market / Order Book  │
                    └──────────┬───────────────────┘
                               │ REST + STOMP/WebSocket
                    ┌──────────▼───────────────────┐
                    │    Spring Boot Backend        │
                    │                               │
                    │  AuthController               │
                    │  MarketController             │
                    │  OrderBookController          │
                    │  SingleSessionRegistry        │
                    │  MarketDataService (cache)    │
                    │  OkxWebSocketManager          │
                    │  OrderBookService             │
                    │  ClientBroadcastService       │
                    └──────────┬───────────────────┘
                               │
              ┌────────────────┴────────────────┐
              │ REST (10s refresh)              │ WSS (live stream)
              ▼                                 ▼
  ┌───────────────────────┐     ┌─────────────────────────────┐
  │  OKX REST API         │     │  OKX WebSocket API          │
  │  /api/v5/market/      │     │  wss://ws.okx.com:8443      │
  │  tickers?instType=SPOT│     │  channel: books             │
  └───────────────────────┘     └─────────────────────────────┘
```

---

## Assumptions

- Only OKX **public** APIs are used — no API key required.
- User credentials are hardcoded (no database).
- The frontend communicates **only** with the backend; no direct OKX calls from the browser.
- Market Overview data auto-refreshes every **10 seconds** via `@Scheduled`.
- Order Book updates are **push-only** via STOMP — the frontend never polls for order book data.
- The top 20 pairs are sorted by **24h volume in quote currency** (`volCcy24h`).
- The `books` OKX WebSocket channel is used (full depth, snapshot + incremental deltas), displaying top 15 levels.

---

## Known Limitations

- User store is hardcoded — no database or admin UI for user management.
- No role-based access control.
- No persistent storage — order book state and market cache are in-memory only.
- SSL certificate validation is bypassed (trust-all) to handle corporate proxy/firewall environments.
- Only OKX spot market is supported.
- One active OKX WebSocket connection is shared for all subscriptions (scales to one process only).
- No unit or integration tests included.

---

## Technology Stack

| Layer | Technology |
|-------|-----------|
| Language | Java 17 |
| Framework | Spring Boot 3.2.5 |
| Security | Spring Security 6 |
| WebSocket (server) | Spring WebSocket + STOMP (SockJS) |
| WebSocket (OKX client) | Java-WebSocket 1.5.4 (TooTallNate) |
| HTTP Client | Spring RestTemplate |
| Build | Gradle 8.5 (wrapper included) |
| Frontend | Vanilla HTML5 / CSS3 / JavaScript |
| STOMP client | SockJS + STOMP.js (CDN) |
