'use strict';

// ─── State ────────────────────────────────────────────────────────────────────
const state = {
    currentUser: null,
    stompClient: null,
    stompSubscription: null,
    currentInstId: null,
    marketRefreshTimer: null
};

// ─── Utilities ────────────────────────────────────────────────────────────────
const $ = id => document.getElementById(id);

function showView(viewId) {
    document.querySelectorAll('.view').forEach(v => v.classList.add('hidden'));
    $(viewId).classList.remove('hidden');
}

function formatPrice(p) {
    const n = parseFloat(p);
    if (isNaN(n)) return p;
    return n >= 1000 ? n.toLocaleString('en-US', {minimumFractionDigits: 2, maximumFractionDigits: 2})
                     : n.toPrecision(6);
}

function formatVolume(v) {
    const n = parseFloat(v);
    if (isNaN(n)) return v;
    if (n >= 1e9) return (n / 1e9).toFixed(2) + 'B';
    if (n >= 1e6) return (n / 1e6).toFixed(2) + 'M';
    if (n >= 1e3) return (n / 1e3).toFixed(2) + 'K';
    return n.toFixed(2);
}

async function apiFetch(url, options = {}) {
    const res = await fetch(url, {credentials: 'include', ...options,
        headers: {'Content-Type': 'application/json', ...(options.headers || {})}});
    const json = await res.json();
    return {ok: res.ok, status: res.status, body: json};
}

// ─── Auth ─────────────────────────────────────────────────────────────────────
async function checkSession() {
    const {ok, body} = await apiFetch('/api/auth/status');
    if (ok && body.code === 200) {
        state.currentUser = body.data;
        showMarketView();
    } else {
        showView('view-login');
    }
}

async function login(username, password) {
    const {ok, body} = await apiFetch('/api/auth/login', {
        method: 'POST',
        body: JSON.stringify({username, password})
    });
    if (ok && body.code === 200) {
        state.currentUser = body.data.username;
        showMarketView();
        return null;
    }
    return body.message || 'Login failed';
}

async function logout() {
    await apiFetch('/api/auth/logout', {method: 'POST'});
    disconnectStomp();
    clearMarketRefresh();
    state.currentUser = null;
    showView('view-login');
}

// ─── Market Overview ──────────────────────────────────────────────────────────
function showMarketView() {
    $('current-user').textContent = '👤 ' + state.currentUser;
    showView('view-market');
    loadMarketData();
    scheduleMarketRefresh();
}

async function loadMarketData() {
    const {ok, body} = await apiFetch('/api/market/tickers');
    if (!ok || body.code !== 200) return;

    const tbody = $('market-tbody');
    const tickers = body.data || [];

    tbody.innerHTML = tickers.map((t, i) => {
        const change = parseFloat(t.change24h);
        const changeClass = change >= 0 ? 'change-up' : 'change-down';
        const changeSign  = change >= 0 ? '+' : '';
        return `<tr class="ticker-row" data-inst="${t.instId}">
            <td class="rank">${i + 1}</td>
            <td class="symbol">${t.instId}</td>
            <td class="price">${formatPrice(t.last)}</td>
            <td class="${changeClass}">${changeSign}${t.change24h}%</td>
            <td class="volume">${formatVolume(t.volCcy24h)}</td>
        </tr>`;
    }).join('');

    $('last-updated').textContent = 'Updated: ' + new Date().toLocaleTimeString();

    tbody.querySelectorAll('.ticker-row').forEach(row => {
        row.addEventListener('click', () => openOrderBook(row.dataset.inst));
    });
}

function scheduleMarketRefresh() {
    clearMarketRefresh();
    state.marketRefreshTimer = setInterval(loadMarketData, 10000);
}

function clearMarketRefresh() {
    if (state.marketRefreshTimer) {
        clearInterval(state.marketRefreshTimer);
        state.marketRefreshTimer = null;
    }
}

// ─── Order Book ───────────────────────────────────────────────────────────────
async function openOrderBook(instId) {
    clearMarketRefresh();
    state.currentInstId = instId;
    $('ob-title').textContent = instId + ' Order Book';
    $('ob-user').textContent = '👤 ' + state.currentUser;
    $('ob-status').textContent = 'Connecting...';
    $('ob-status').className = 'status-badge connecting';
    $('bids-tbody').innerHTML = '';
    $('asks-tbody').innerHTML = '';
    showView('view-orderbook');

    // Subscribe backend to OKX
    await apiFetch('/api/orderbook/subscribe', {
        method: 'POST',
        body: JSON.stringify({instId})
    });

    connectStomp(instId);
}

function connectStomp(instId) {
    disconnectStomp();

    const sock = new SockJS('/ws');
    state.stompClient = Stomp.over(sock);
    state.stompClient.debug = null; // silence debug logs

    state.stompClient.connect({}, () => {
        $('ob-status').textContent = 'Live';
        $('ob-status').className = 'status-badge live';

        state.stompSubscription = state.stompClient.subscribe(
            '/topic/orderbook/' + instId,
            frame => renderOrderBook(JSON.parse(frame.body))
        );
    }, () => {
        $('ob-status').textContent = 'Disconnected';
        $('ob-status').className = 'status-badge disconnected';
    });
}

function disconnectStomp() {
    if (state.stompSubscription) {
        try { state.stompSubscription.unsubscribe(); } catch(e) {}
        state.stompSubscription = null;
    }
    if (state.stompClient && state.stompClient.connected) {
        try { state.stompClient.disconnect(); } catch(e) {}
    }
    state.stompClient = null;
}

function renderOrderBook(dto) {
    const bids = dto.bids || [];
    const asks = dto.asks || [];

    // Asks: show lowest ask at bottom (reverse for display)
    $('asks-tbody').innerHTML = [...asks].reverse().map(level =>
        `<tr class="ask-row">
            <td class="ask-price">${formatPrice(level.price)}</td>
            <td class="size">${level.size}</td>
        </tr>`
    ).join('');

    $('bids-tbody').innerHTML = bids.map(level =>
        `<tr class="bid-row">
            <td class="bid-price">${formatPrice(level.price)}</td>
            <td class="size">${level.size}</td>
        </tr>`
    ).join('');

    // Spread & mid price
    if (bids.length > 0 && asks.length > 0) {
        const bestBid = parseFloat(bids[0].price);
        const bestAsk = parseFloat(asks[0].price);
        const spread  = (bestAsk - bestBid).toFixed(6);
        const mid     = ((bestBid + bestAsk) / 2).toFixed(4);
        $('spread-value').textContent = `Spread: ${spread}`;
        $('mid-price').textContent = `Mid: ${formatPrice(mid)}`;
    }
}

async function leaveOrderBook() {
    disconnectStomp();
    if (state.currentInstId) {
        await apiFetch('/api/orderbook/unsubscribe', {
            method: 'POST',
            body: JSON.stringify({instId: state.currentInstId})
        });
        state.currentInstId = null;
    }
    showMarketView();
}

// ─── Event Listeners ──────────────────────────────────────────────────────────
$('login-form').addEventListener('submit', async e => {
    e.preventDefault();
    const btn = $('login-btn');
    btn.disabled = true;
    btn.textContent = 'Signing in...';

    const err = await login($('username').value, $('password').value);
    if (err) {
        const el = $('login-error');
        el.textContent = err;
        el.classList.remove('hidden');
    }
    btn.disabled = false;
    btn.textContent = 'Sign In';
});

$('logout-btn').addEventListener('click', logout);
$('ob-logout-btn').addEventListener('click', async () => {
    disconnectStomp();
    await logout();
});
$('back-btn').addEventListener('click', leaveOrderBook);

// ─── Bootstrap ────────────────────────────────────────────────────────────────
checkSession();
