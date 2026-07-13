package com.marketdata.model;

import com.marketdata.dto.OrderBookDto;
import com.marketdata.dto.OrderBookLevel;

import java.math.BigDecimal;
import java.util.Comparator;
import java.util.List;
import java.util.TreeMap;
import java.util.concurrent.locks.ReadWriteLock;
import java.util.concurrent.locks.ReentrantReadWriteLock;

public class OrderBook {

    private final String instId;
    // bids: highest price first
    private final TreeMap<BigDecimal, BigDecimal> bids = new TreeMap<>(Comparator.reverseOrder());
    // asks: lowest price first
    private final TreeMap<BigDecimal, BigDecimal> asks = new TreeMap<>();
    private volatile long timestamp;

    private final ReadWriteLock lock = new ReentrantReadWriteLock();

    public OrderBook(String instId) {
        this.instId = instId;
    }

    /**
     * Replace entire book with snapshot data.
     * Each level entry: [price, size, deprecated, numOrders]
     */
    public void applySnapshot(List<List<String>> rawBids, List<List<String>> rawAsks, long ts) {
        lock.writeLock().lock();
        try {
            bids.clear();
            asks.clear();
            rawBids.forEach(level -> bids.put(new BigDecimal(level.get(0)), new BigDecimal(level.get(1))));
            rawAsks.forEach(level -> asks.put(new BigDecimal(level.get(0)), new BigDecimal(level.get(1))));
            this.timestamp = ts;
        } finally {
            lock.writeLock().unlock();
        }
    }

    /**
     * Apply incremental delta. Size == 0 means remove that price level.
     */
    public void applyDelta(List<List<String>> rawBids, List<List<String>> rawAsks, long ts) {
        lock.writeLock().lock();
        try {
            applyLevels(bids, rawBids);
            applyLevels(asks, rawAsks);
            this.timestamp = ts;
        } finally {
            lock.writeLock().unlock();
        }
    }

    private void applyLevels(TreeMap<BigDecimal, BigDecimal> book, List<List<String>> levels) {
        for (List<String> level : levels) {
            BigDecimal price = new BigDecimal(level.get(0));
            BigDecimal size  = new BigDecimal(level.get(1));
            if (size.compareTo(BigDecimal.ZERO) == 0) {
                book.remove(price);
            } else {
                book.put(price, size);
            }
        }
    }

    public OrderBookDto toDto(int depth) {
        lock.readLock().lock();
        try {
            List<OrderBookLevel> bidLevels = bids.entrySet().stream()
                .limit(depth)
                .map(e -> new OrderBookLevel(e.getKey().toPlainString(), e.getValue().toPlainString(), 0))
                .toList();
            List<OrderBookLevel> askLevels = asks.entrySet().stream()
                .limit(depth)
                .map(e -> new OrderBookLevel(e.getKey().toPlainString(), e.getValue().toPlainString(), 0))
                .toList();
            return new OrderBookDto(instId, bidLevels, askLevels, timestamp);
        } finally {
            lock.readLock().unlock();
        }
    }

    public String getInstId() { return instId; }
}
