# Market Data Service — Design Overview

---

## 1. Approach & Design Philosophy

The system is designed around three principles:

1. **Strict Proxy Pattern** — The browser never touches OKX. All market data flows through the backend.
2. **Single Responsibility per Layer** — Each class owns exactly one concern (fetching, parsing, caching, broadcasting, securing).
3. **Clean Resource Lifecycle** — WebSocket subscriptions are tied to authenticated sessions. When a session ends, its OKX subscription is torn down.

### Key Design Decisions

| Decision | Choice | Rationale |
|---|---|---|
| Client → Backend transport | STOMP over WebSocket | Natural fit for push-based order book; browser SockJS fallback |
| Backend → OKX transport | Java-WebSocket (JSR-356) | Lightweight, no Reactor dependency needed |
| Session enforcement | `HttpSessionEventPublisher` + custom `SessionRegistry` | Server-side; works with Spring Security session lifecycle |
| Order book state | In-memory `ConcurrentHashMap` keyed by `instId` | No persistence needed; rebuilt from OKX snapshots |
| Market data cache | `@Scheduled` + `AtomicReference` | Simple 10-second refresh; no external cache needed |
| Auth | Spring Security form login + session cookie | Matches browser UI pattern; no JWT complexity |

---

## 2. Full Package & Class Inventory

```
com.marketdata
├── MarketDataServiceApplication.java          ← Spring Boot entry point
│
├── config/
│   ├── SecurityConfig.java                    ← HTTP security, form login, CSRF
│   ├── WebSocketBrokerConfig.java             ← STOMP broker, /ws endpoint
│   └── AppConfig.java                         ← RestTemplate, ObjectMapper beans
│
├── controller/
│   ├── AuthController.java                    ← POST /api/auth/login, /logout, GET /status
│   ├── MarketController.java                  ← GET /api/market/tickers
│   └── OrderBookController.java               ← POST /api/orderbook/subscribe, /unsubscribe
│
├── dto/
│   ├── LoginRequest.java                      ← { username, password }
│   ├── LoginResponse.java                     ← { success, message, username }
│   ├── TickerDto.java                         ← { instId, last, change24h, vol24h }
│   ├── OrderBookDto.java                      ← { instId, bids[], asks[], ts }
│   ├── OrderBookLevel.java                    ← { price, size, numOrders }
│   └── ApiResponse<T>.java                    ← { code, message, data }
│
├── model/
│   ├── User.java                              ← { username, passwordHash, roles }
│   └── OrderBook.java                         ← live bid/ask state for one instId
│
├── security/
│   ├── CustomUserDetailsService.java          ← in-memory user store
│   ├── SingleSessionRegistry.java             ← enforces one session per user
│   ├── AuthSuccessHandler.java                ← on login: invalidate old session
│   └── AuthFailureHandler.java                ← returns JSON 401
│
├── service/
│   ├── MarketDataService.java                 ← caches top-20 tickers, @Scheduled refresh
│   ├── OkxRestService.java                    ← calls OKX REST /api/v5/market/tickers
│   ├── OkxWebSocketManager.java              ← lifecycle of OKX WS connection
│   └── OrderBookService.java                  ← processes OKX updates, broadcasts to clients
│
├── websocket/
│   ├── OkxWebSocketClient.java                ← JSR-356 endpoint connecting to OKX WS
│   ├── OkxMessageHandler.java                 ← parses OKX JSON frames
│   └── ClientBroadcastService.java            ← SimpMessagingTemplate wrapper
│
└── exception/
    ├── GlobalExceptionHandler.java            ← @ControllerAdvice
    ├── MarketDataException.java               ← runtime exception for OKX failures
    └── SessionConflictException.java          ← thrown when session already exists
```

**Static resources** (`src/main/resources/static/`):
```
static/
├── index.html        ← SPA shell (login / market overview / order book views)
├── app.js            ← view routing, REST calls, STOMP subscription logic
└── style.css
```

---

## 3. Detailed Class Descriptions

### 3.1 Entry Point

**`MarketDataServiceApplication`**
- Annotated `@SpringBootApplication`
- Registers `HttpSessionEventPublisher` bean (required for Spring Security session events)

---

### 3.2 Config Layer

**`SecurityConfig`** (`@Configuration`, `@EnableWebSecurity`)
```
Fields : none
Methods:
  + filterChain(HttpSecurity) : SecurityFilterChain
  + passwordEncoder()         : PasswordEncoder          [Bean]
  + authSuccessHandler()      : AuthSuccessHandler        [Bean]
  + authFailureHandler()      : AuthFailureHandler        [Bean]
```
- Disables CSRF for `/api/**`  
- Configures form login with custom success/failure handlers  
- Sets session creation to `IF_REQUIRED`; max sessions = 1 enforced via `SingleSessionRegistry`

**`WebSocketBrokerConfig`** (`@Configuration`, `@EnableWebSocketMessageBroker`)
```
Methods:
  + registerStompEndpoints(StompEndpointRegistry)  ← registers /ws with SockJS
  + configureMessageBroker(MessageBrokerRegistry)  ← in-memory broker on /topic, app prefix /app
```

**`AppConfig`** (`@Configuration`)
```
Methods:
  + restTemplate()   : RestTemplate   [Bean]
  + objectMapper()   : ObjectMapper   [Bean]
```

---

### 3.3 Controller Layer

**`AuthController`** (`@RestController`, `/api/auth`)
```
Fields  : SingleSessionRegistry sessionRegistry
Methods :
  + login(LoginRequest, HttpSession, Authentication) : ResponseEntity<LoginResponse>   POST /login
  + logout(HttpSession)                              : ResponseEntity<ApiResponse>      POST /logout
  + status(Authentication)                           : ResponseEntity<ApiResponse>      GET  /status
```
- `/login` delegates actual authentication to Spring Security; this controller only reads the result
- On success, calls `sessionRegistry.registerSession(username, session)`

**`MarketController`** (`@RestController`, `/api/market`)
```
Fields  : MarketDataService marketDataService
Methods :
  + getTickers() : ResponseEntity<ApiResponse<List<TickerDto>>>   GET /tickers
```

**`OrderBookController`** (`@RestController`, `/api/orderbook`)
```
Fields  : OkxWebSocketManager wsManager
          OrderBookService     orderBookService
Methods :
  + subscribe(instId, Principal)   : ResponseEntity<ApiResponse>   POST /subscribe
  + unsubscribe(instId, Principal) : ResponseEntity<ApiResponse>   POST /unsubscribe
  + snapshot(instId)               : ResponseEntity<ApiResponse<OrderBookDto>>  GET /{instId}
```

---

### 3.4 DTO Layer

**`LoginRequest`**
```java
record LoginRequest(String username, String password) {}
```

**`LoginResponse`**
```java
record LoginResponse(boolean success, String message, String username) {}
```

**`TickerDto`**
```java
record TickerDto(String instId, String last, String change24h, String vol24h) {}
```

**`OrderBookLevel`**
```java
record OrderBookLevel(String price, String size, int numOrders) {}
```

**`OrderBookDto`**
```java
record OrderBookDto(String instId,
                    List<OrderBookLevel> bids,   // top 15, descending price
                    List<OrderBookLevel> asks,   // top 15, ascending price
                    long timestamp) {}
```

**`ApiResponse<T>`**
```java
record ApiResponse<T>(int code, String message, T data) {
    static <T> ApiResponse<T> ok(T data) { ... }
    static <T> ApiResponse<T> error(int code, String msg) { ... }
}
```

---

### 3.5 Model Layer

**`User`**
```java
class User {
  - String   username String   passwordHash     // BCrypt
  - List<String> roles
  + getAuthorities() : Collection<GrantedAuthority>
}
```

**`OrderBook`**
```java
class OrderBook {
  - String                         instId
  - NavigableMap<BigDecimal,BigDecimal> bids   // price → size, reverse order
  - NavigableMap<BigDecimal,BigDecimal> asks   // price → size, natural order
  - long                           timestamp
  + applySnapshot(raw bids, raw asks) : void
  + applyDelta(action, side, price, size) : void   // "update" | "delete"
  + toDto(int depth) : OrderBookDto
}
```

---

### 3.6 Security Layer

**`CustomUserDetailsService`** (implements `UserDetailsService`)
```
Fields  : Map<String,User> userStore   // populated at @PostConstruct
Methods :
  + loadUserByUsername(String) : UserDetails
```
- Default user: `admin / BCrypt("admin123")`

**`SingleSessionRegistry`** (`@Component`)
```
Fields  : ConcurrentHashMap<String, HttpSession> activeSessions   // username → session
Methods :
  + registerSession(username, HttpSession) : void
      → if existing session found: invalidate it, then put new session
  + removeSession(username) : void
  + getActiveSession(username) : Optional<HttpSession>
  + isSessionActive(sessionId) : boolean
```
- Listens to `HttpSessionDestroyedEvent` to auto-clean the map

**`AuthSuccessHandler`** (implements `AuthenticationSuccessHandler`)
```
Methods :
  + onAuthenticationSuccess(request, response, authentication) : void
      → calls SingleSessionRegistry.registerSession(...)
      → writes JSON LoginResponse to response
```

**`AuthFailureHandler`** (implements `AuthenticationFailureHandler`)
```
Methods :
  + onAuthenticationFailure(request, response, exception) : void
      → writes JSON 401 ApiResponse to response
```

---

### 3.7 Service Layer

**`OkxRestService`** (`@Service`)
```
Fields  : RestTemplate  restTemplate
          ObjectMapper   mapper
          String         OKX_TICKERS_URL = "https://www.okx.com/api/v5/market/tickers?instType=SPOT"
Methods :
  + fetchTopTickers(int limit) : List<TickerDto>
      → HTTP GET → parse "data" array → sort by vol24h DESC → take top N → map to TickerDto
```

**`MarketDataService`** (`@Service`)
```
Fields  : OkxRestService               okxRestService
          AtomicReference<List<TickerDto>> cache
          ScheduledExecutorService     scheduler
Methods :
  + getTopTickers() : List<TickerDto>   ← returns cached value
  + @Scheduled(fixedDelay=10000) refresh() : void   ← updates cache
```

**`OrderBookService`** (`@Service`)
```
Fields  : ConcurrentHashMap<String, OrderBook> books
          ClientBroadcastService               broadcaster
Methods :
  + handleSnapshot(instId, rawBids, rawAsks, ts) : void
  + handleDelta(instId, rawUpdates, ts) : void
  + getCurrentBook(instId) : Optional<OrderBook>
  + removeBook(instId) : void
```

**`OkxWebSocketManager`** (`@Service`)
```
Fields  : OkxWebSocketClient              client
          Set<String>                     activeSubscriptions
          AtomicBoolean                   connected
Methods :
  + subscribe(instId) : void
      → if not connected: connect() then send subscribe frame
      → track in activeSubscriptions
  + unsubscribe(instId) : void
      → send unsubscribe frame → remove from activeSubscriptions
      → if set empty: disconnect()
  + reconnect() : void    ← called by OkxWebSocketClient on close
  + connect() : void
  + disconnect() : void
```

---

### 3.8 WebSocket Layer

**`OkxWebSocketClient`** (JSR-356 `@ClientEndpoint`)
```
Fields  : Session              wsSession
          OkxMessageHandler    messageHandler
          OkxWebSocketManager  manager         // callback on close
Methods :
  + @OnOpen    onOpen(Session) : void
  + @OnMessage onMessage(String) : void   → delegates to OkxMessageHandler
  + @OnClose   onClose(CloseReason) : void → triggers manager.reconnect()
  + @OnError   onError(Throwable) : void
  + sendText(String json) : void
```

**`OkxMessageHandler`** (`@Component`)
```
Fields  : OrderBookService orderBookService
          ObjectMapper      mapper
Methods :
  + handle(String rawJson) : void
      → parse "event" field (subscribe/error) or "arg.channel" (books5)
      → if action=="snapshot": orderBookService.handleSnapshot(...)
      → if action=="update":   orderBookService.handleDelta(...)
```
OKX frame format understood:
```json
{ "arg": { "channel": "books5", "instId": "BTC-USDT" },
  "action": "snapshot",
  "data": [{ "bids": [...], "asks": [...], "ts": "..." }] }
```

**`ClientBroadcastService`** (`@Service`)
```
Fields  : SimpMessagingTemplate messagingTemplate
Methods :
  + broadcastOrderBook(OrderBookDto dto) : void
      → messagingTemplate.convertAndSend("/topic/orderbook/" + dto.instId(), dto)
```

---

### 3.9 Exception Layer

**`GlobalExceptionHandler`** (`@ControllerAdvice`)
```
Methods :
  + handleMarketDataException(MarketDataException) : ResponseEntity<ApiResponse>   → 503
  + handleSessionConflict(SessionConflictException) : ResponseEntity<ApiResponse>  → 409
  + handleIllegalArgument(IllegalArgumentException) : ResponseEntity<ApiResponse>  → 400
  + handleGeneric(Exception) : ResponseEntity<ApiResponse>                         → 500
```

**`MarketDataException`** extends `RuntimeException`  
**`SessionConflictException`** extends `RuntimeException`

---

## 4. UML Diagrams

### 4.1 Class Diagram — Security & Session

```
┌─────────────────────────────────────┐
│         SecurityConfig              │
│─────────────────────────────────────│
│ + filterChain() : SecurityFilterChain│
│ + passwordEncoder() : PasswordEncoder│
└───────────────┬─────────────────────┘
                │uses
    ┌───────────▼───────────┐    ┌────────────────────────────┐
    │  AuthSuccessHandler   │    │   AuthFailureHandler       │
    │───────────────────────│    │────────────────────────────│
    │ -sessionRegistry      │    │ + onAuthenticationFailure()│
    │ + onAuthSuccess()     │    └────────────────────────────┘
    └───────────┬───────────┘
                │calls
    ┌───────────▼────────────────────────┐
    │       SingleSessionRegistry        │
    │────────────────────────────────────│
    │ -activeSessions: Map<String,Session>│
    │ + registerSession(user, session)   │
    │ + removeSession(user)              │
    │ + isSessionActive(sessionId)       │
    └────────────────────────────────────┘
                ▲
                │listens to HttpSessionDestroyedEvent
    ┌───────────┴────────────────────────┐
    │   CustomUserDetailsService         │
    │────────────────────────────────────│
    │ -userStore: Map<String,User>       │
    │ + loadUserByUsername()             │
    └────────────────────────────────────┘
                │loads
    ┌───────────▼───────────┐
    │         User          │
    │───────────────────────│
    │ -username: String     │
    │ -passwordHash: String │
    │ -roles: List<String>  │
    └───────────────────────┘
```

---

### 4.2 Class Diagram — Market Data Pipeline

```
┌─────────────────────────┐         ┌──────────────────────────┐
│    MarketController     │────────▶│    MarketDataService     │
│─────────────────────────│  uses   │──────────────────────────│
│ + getTickers()          │         │ -cache: AtomicRef<List>  │
└─────────────────────────┘         │ + getTopTickers()        │
                                    │ + refresh() @Scheduled   │
                                    └────────────┬─────────────┘
                                                 │uses
                                    ┌────────────▼─────────────┐
                                    │     OkxRestService       │
                                    │──────────────────────────│
                                    │ -restTemplate            │
                                    │ + fetchTopTickers(limit) │
                                    └──────────────────────────┘
                                             calls ▼
                                    https://www.okx.com/api/v5/market/tickers
```

---

### 4.3 Class Diagram — Order Book Pipeline

```
┌────────────────────────┐    ┌───────────────────────────┐
│  OrderBookController   │───▶│   OkxWebSocketManager     │
│────────────────────────│    │───────────────────────────│
│ + subscribe(instId)    │    │ -client: OkxWsClient      │
│ + unsubscribe(instId)  │    │ -activeSubscriptions: Set │
│ + snapshot(instId)     │    │ + subscribe(instId)       │
└────────────────────────┘    │ + unsubscribe(instId)     │
                              │ + reconnect()             │
                              └────────────┬──────────────┘
                                           │owns
                              ┌────────────▼──────────────┐
                              │    OkxWebSocketClient     │
                              │───────────────────────────│
                              │ @ClientEndpoint (JSR-356) │
                              │ + onOpen()                │
                              │ + onMessage() ────────────┼──▶ OkxMessageHandler
                              │ + onClose()               │
                              │ + sendText()              │
                              └───────────────────────────┘

┌───────────────────────┐    ┌─────────────────────────────┐
│   OkxMessageHandler   │───▶│      OrderBookService       │
│───────────────────────│    │─────────────────────────────│
│ + handle(rawJson)     │    │ -books: Map<instId,OrderBook>│
└───────────────────────┘    │ + handleSnapshot(...)       │
                             │ + handleDelta(...)          │
                             │ + getCurrentBook(instId)    │
                             └────────────┬────────────────┘
                                          │calls
                             ┌────────────▼────────────────┐
                             │   ClientBroadcastService    │
                             │─────────────────────────────│
                             │ -messagingTemplate          │
                             │ + broadcastOrderBook(dto)   │
                             └─────────────────────────────┘
                                          │
                                STOMP /topic/orderbook/{instId}
                                          │
                                    Browser Client
```

---

### 4.4 Class Diagram — OrderBook Model

```
┌────────────────────────────────────────────────────┐
│                      OrderBook                     │
│────────────────────────────────────────────────────│
│ -instId    : String                                │
│ -bids      : NavigableMap<BigDecimal, BigDecimal>  │ ← reverse order (highest first)
│ -asks      : NavigableMap<BigDecimal, BigDecimal>  │ ← natural order (lowest first)
│ -timestamp : long                                  │
│────────────────────────────────────────────────────│
│ + applySnapshot(rawBids, rawAsks, ts) : void       │
│ + applyDelta(action, side, price, size) : void     │
│ + toDto(depth) : OrderBookDto                      │
└────────────────────────────────────────────────────┘
         │ produces
┌────────▼────────────────────────────┐
│            OrderBookDto             │
│─────────────────────────────────────│
│ + instId    : String                │
│ + bids      : List<OrderBookLevel>  │ ← top 15
│ + asks      : List<OrderBookLevel>  │ ← top 15
│ + timestamp : long                  │
└─────────────────────────────────────┘
         │ contains
┌────────▼──────────────────┐
│      OrderBookLevel       │
│───────────────────────────│
│ + price     : String      │
│ + size      : String      │
│ + numOrders : int         │
└───────────────────────────┘
```

---

### 4.5 Sequence Diagram — Login & Single Session Enforcement

```
Browser          AuthController    Spring Security    SingleSessionRegistry    HttpSession
  │                   │                  │                     │                   │
  │── POST /login ───▶│                  │                     │                   │
  │                   │── authenticate ─▶│                     │                   │
  │                   │                  │── loadUserByUsername▶CustomUserDetails   │
  │                   │                  │◀─ UserDetails ───────│                   │
  │                   │◀─ Authentication─│                     │                   │
  │                   │                  │                     │                   │
  │                   │─ AuthSuccessHandler.onAuthSuccess() ──▶│                   │
  │                   │                  │          getActiveSession(username)      │
  │                   │                  │                     │──▶ old session?    │
  │                   │                  │                     │     invalidate()   │
  │                   │                  │                     │── registerSession(username, newSession)
  │                   │                  │                     │                   │
  │◀── 200 + cookie ──│                  │                     │                   │
  │                   │                  │                     │                   │

  ── If user logs in again from another tab/browser:
  │── POST /login ───▶│ ...same flow... │                     │                   │
  │                   │                  │          finds existing session          │
  │                   │                  │                     │── invalidate(old) │
  │                   │                  │                     │── register(new)   │
  │◀── 200 + new cookie─│                │                     │                   │
```

---

### 4.6 Sequence Diagram — Order Book Subscription & Streaming

```
Browser      OrderBookController   OkxWebSocketManager   OkxWebSocketClient   OKX WS Server
  │                │                       │                      │                  │
  │─POST /subscribe│                       │                      │                  │
  │  {instId}      │                       │                      │                  │
  │                │── subscribe(instId) ─▶│                      │                  │
  │                │                       │─ if not connected ──▶│                  │
  │                │                       │                      │── WS connect() ─▶│
  │                │                       │                      │◀─ onOpen() ───────│
  │                │                       │── sendSubscribeFrame▶│                  │
  │                │                       │                      │── subscribe msg ─▶│
  │◀── 200 OK ─────│                       │                      │                  │
  │                │                       │                      │                  │
  │── STOMP connect (SockJS /ws) ──────────────────────────────────────────────────▶│(broker)
  │── SUBSCRIBE /topic/orderbook/BTC-USDT ─────────────────────────────────────────▶│
  │                │                       │                      │                  │
  │                │                       │                      │◀─ snapshot frame ─│
  │                │                       │                      │                  │
  │                │                 OkxMessageHandler ◀──────────│                  │
  │                │                 OrderBookService.handleSnapshot()                │
  │                │                 ClientBroadcastService.broadcastOrderBook()      │
  │                │                 /topic/orderbook/BTC-USDT                        │
  │◀─ STOMP MESSAGE (/topic/orderbook/BTC-USDT) ────────────────────────────────────│
  │  [render bids/asks table]             │                      │                  │
  │                │                       │                      │◀─ delta frame ────│
  │                │                 ... same path ... broadcast ▶│                  │
  │◀─ STOMP MESSAGE (delta update) ────────────────────────────────────────────────────
```

---

### 4.7 Sequence Diagram — Market Overview Auto-Refresh

```
MarketDataService (@Scheduled)     OkxRestService              OKX REST API
        │                               │                           │
        │── refresh() every 10s ───────▶│                           │
        │                               │── GET /api/v5/market/tickers?instType=SPOT
        │                               │                           │
        │                               │◀── JSON response ─────────│
        │                               │  sort by vol24h DESC      │
        │                               │  take top 20              │
        │◀── List<TickerDto> ───────────│                           │
        │  update AtomicReference cache │                           │
        │                               │                           │

Browser         MarketController       MarketDataService
  │                  │                       │
  │── GET /api/market/tickers ──────────────▶│
  │                  │── getTopTickers() ───▶│
  │                  │◀── List<TickerDto> ───│  (returns cached value, no OKX call)
  │◀── 200 JSON ─────│                       │
  │  [render table, schedule next poll]      │
```

---

### 4.8 Component Diagram

```
┌──────────────────────────────────────────────────────────────────────────────┐
│                           Browser (SPA)                                      │
│                                                                              │
│  ┌─────────────┐   ┌────────────────────────────┐   ┌──────────────────┐   │
│  │ Login View  │   │   Market Overview View      │   │ Order Book View  │   │
│  │ POST /login │   │ GET /api/market/tickers     │   │ STOMP subscribe  │   │
│  └──────┬──────┘   └────────────┬───────────────┘   └────────┬─────────┘   │
└─────────┼──────────────────────┼──────────────────────────────┼─────────────┘
          │ HTTP                  │ HTTP/JSON                    │ WebSocket/STOMP
          │                       │                              │
┌─────────▼───────────────────────▼──────────────────────────────▼─────────────┐
│                        Spring Boot Backend                                    │
│                                                                               │
│  ┌──────────────┐  ┌────────────────────┐  ┌──────────────────────────────┐  │
│  │AuthController│  │  MarketController  │  │    WebSocket Broker (STOMP)  │  │
│  │              │  │                    │  │    /topic/orderbook/{instId}  │  │
│  └──────┬───────┘  └─────────┬──────────┘  └──────────────┬───────────────┘  │
│         │                    │                              │                  │
│  ┌──────▼───────┐  ┌─────────▼──────────┐  ┌─────────────▼──────────────┐   │
│  │SingleSession │  │ MarketDataService  │  │ ClientBroadcastService     │   │
│  │Registry      │  │ (10s cache)        │  │                            │   │
│  └──────────────┘  └─────────┬──────────┘  └─────────────▲──────────────┘   │
│                              │                             │                  │
│                   ┌──────────▼──────────┐   ┌─────────────┴──────────────┐   │
│                   │  OkxRestService     │   │    OrderBookService        │   │
│                   └──────────┬──────────┘   └─────────────▲──────────────┘   │
│                              │                             │                  │
│                              │              ┌─────────────┴──────────────┐   │
│                              │              │    OkxMessageHandler       │   │
│                              │              └─────────────▲──────────────┘   │
│                              │                             │                  │
│                              │              ┌─────────────┴──────────────┐   │
│                              │              │  OkxWebSocketClient        │   │
│                              │              │  (JSR-356 @ClientEndpoint) │   │
│                              │              └──────────────┬─────────────┘   │
└──────────────────────────────┼──────────────────────────────┼─────────────────┘
                               │ HTTPS REST                   │ WSS
                    ┌──────────▼──────────┐   ┌──────────────▼──────────────┐
                    │  OKX REST API       │   │   OKX WebSocket API         │
                    │  /api/v5/market/    │   │   wss://ws.okx.com:8443/ws/v5│
                    │  tickers?instType=  │   │   /public                   │
                    │  SPOT               │   │   channel: books5           │
                    └─────────────────────┘   └─────────────────────────────┘
```

---

### 4.9 State Diagram — OKX WebSocket Connection

```
        ┌──────────┐
        │  INITIAL │
        └────┬─────┘
             │ subscribe(instId) called
             ▼
        ┌──────────────┐
        │ CONNECTING   │──── onOpen() ────────▶┌──────────────┐
        └──────────────┘                        │  CONNECTED   │
             ▲                                  │  (subscribed)│
             │ reconnect() after close          └──────┬───────┘
             │                                         │
        ┌────┴─────────┐                               │ onClose() / error
        │ RECONNECTING │◀──────────────────────────────┘
        └──────────────┘
             │ after all unsubscribe()
             ▼
        ┌──────────────┐
        │ DISCONNECTED │
        └──────────────┘
```

---

### 4.10 State Diagram — User Session

```
        ┌─────────────┐
        │   ANONYMOUS  │
        └──────┬───────┘
               │ POST /login (valid credentials)
               ▼
        ┌─────────────┐     login from new device/browser
        │ ACTIVE      │────────────────────────────────▶ old session INVALIDATED
        │ SESSION     │                                  new session ACTIVE
        └──────┬───────┘
               │ POST /logout
               │ OR session timeout
               │ OR new login detected
               ▼
        ┌─────────────┐
        │ INVALIDATED  │
        └─────────────┘
```

---

## 5. API Endpoints Reference

### REST Endpoints

| Method | Path | Auth | Description |
|--------|------|------|-------------|
| POST | `/api/auth/login` | No | Login |
| POST | `/api/auth/logout` | Yes | Logout |
| GET | `/api/auth/status` | Yes | Check session |
| GET | `/api/market/tickers` | Yes | Top 20 tickers |
| POST | `/api/orderbook/subscribe` | Yes | Subscribe to OB |
| POST | `/api/orderbook/unsubscribe` | Yes | Unsubscribe from OB |
| GET | `/api/orderbook/{instId}` | Yes | Current OB snapshot |

### WebSocket (STOMP)

| Endpoint | Type | Description |
|----------|------|-------------|
| `/ws` (SockJS) | Connect | STOMP handshake |
| `/topic/orderbook/{instId}` | Subscribe | Live order book updates |

### OKX APIs Used

| Type | URL | Purpose |
|------|-----|---------|
| REST | `GET https://www.okx.com/api/v5/market/tickers?instType=SPOT` | Fetch all spot tickers |
| WS | `wss://ws.okx.com:8443/ws/v5/public` | Order book stream |
| WS channel | `books5` | 5-level book (extend to `books` for 15) |

---

## 6. Single Session Enforcement — How It Works

When a user logs in:

1. **`AuthSuccessHandler.onAuthenticationSuccess()`** fires after Spring Security authenticates credentials.
2. It calls **`SingleSessionRegistry.registerSession(username, newSession)`**.
3. The registry checks `activeSessions` map for an existing entry for that username.
4. If found, it calls **`oldSession.invalidate()`** — this triggers Spring's `HttpSessionDestroyedEvent`.
5. The registry's `@EventListener` for `HttpSessionDestroyedEvent` removes the old entry.
6. The new session is stored in the map under the username key.
7. The new session cookie is returned to the client.

Result: the previous browser tab/client receives a 401 on the next request and is redirected to login.

```java
// SingleSessionRegistry.registerSession() pseudocode
synchronized(username.intern()) {
    HttpSession existing = activeSessions.get(username);
    if (existing != null && !existing.getId().equals(newSession.getId())) {
        existing.invalidate();   // fires HttpSessionDestroyedEvent
    }
    activeSessions.put(username, newSession);
}
```

---

## 7. Error Handling Matrix

| Scenario | Detected By | Response |
|---|---|---|
| Wrong password | Spring Security | 401 JSON via `AuthFailureHandler` |
| No session / expired | Spring Security | 401 JSON |
| Second login detected | `SingleSessionRegistry` | Old session invalidated; new session granted |
| OKX REST timeout | `OkxRestService` catch | 503 via `GlobalExceptionHandler` + stale cache served |
| OKX WS disconnect | `OkxWebSocketClient.onClose` | Exponential back-off reconnect in `OkxWebSocketManager` |
| Invalid instId subscribed | `OrderBookController` | 400 Bad Request |
| Client disconnects STOMP | Spring STOMP session event | No-op; broker removes subscriber automatically |

---

## 8. Threading Model

| Thread | Owner | Purpose |
|---|---|---|
| HTTP request thread pool | Tomcat | Handles REST requests |
| Scheduler thread | `@Scheduled` | OKX ticker refresh every 10s |
| OKX WS I/O thread | JSR-356 container | Receives OKX WebSocket frames |
| STOMP message thread | Spring broker | Dispatches messages to subscribers |

`OrderBook` state mutation is guarded by `synchronized` blocks or `ReentrantReadWriteLock` to prevent race between OKX I/O thread writes and HTTP snapshot reads.

---

## 9. Frontend Flow (app.js)

```
Page Load
    │
    ▼
Check GET /api/auth/status
    ├─ 401 → show Login View
    └─ 200 → show Market Overview

Login View
    │ submit
    ▼
POST /api/auth/login
    ├─ error → show error message
    └─ success → navigate to Market Overview

Market Overview
    │ on load
    ▼
GET /api/market/tickers → render table
setInterval(10000) → repeat

    │ user clicks row
    ▼
navigate to Order Book View (instId)

Order Book View
    │ on load
    ▼
POST /api/orderbook/subscribe { instId }
STOMP connect → SUBSCRIBE /topic/orderbook/{instId}
    │ on message
    ▼
update bids/asks table (diff rows, highlight changes)

    │ on navigate away
    ▼
STOMP unsubscribe
POST /api/orderbook/unsubscribe { instId }
```

---

## 10. Maven / Build Dependencies (pom.xml additions needed)

```xml
<!-- Spring Boot Web, Security, WebSocket -->
<dependency>spring-boot-starter-web</dependency>
<dependency>spring-boot-starter-security</dependency>
<dependency>spring-boot-starter-websocket</dependency>

<!-- JSR-356 WebSocket client (to connect to OKX) -->
<dependency>javax.websocket:javax.websocket-client-impl</dependency>
<!-- OR use OkHttp WebSocket for simpler async API -->

<!-- Lombok (optional, for record-like boilerplate reduction) -->
<dependency>lombok</dependency>

<!-- Jackson is included transitively via spring-boot-starter-web -->
```
