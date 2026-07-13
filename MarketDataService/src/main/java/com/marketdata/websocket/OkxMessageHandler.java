package com.marketdata.websocket;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.marketdata.service.OrderBookService;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.stereotype.Component;

import java.util.ArrayList;
import java.util.List;

@Component
public class OkxMessageHandler {

    private static final Logger log = LoggerFactory.getLogger(OkxMessageHandler.class);

    private final OrderBookService orderBookService;
    private final ObjectMapper objectMapper;

    public OkxMessageHandler(OrderBookService orderBookService, ObjectMapper objectMapper) {
        this.orderBookService = orderBookService;
        this.objectMapper = objectMapper;
    }

    public void handle(String rawJson) {
        try {
            JsonNode root = objectMapper.readTree(rawJson);

            // Handle event frames (subscribe confirmation, error)
            if (root.has("event")) {
                String event = root.path("event").asText();
                if ("error".equals(event)) {
                    log.error("OKX WS error event: code={} msg={}",
                        root.path("code").asText(), root.path("msg").asText());
                } else {
                    log.debug("OKX WS event: {}", event);
                }
                return;
            }

            // Handle data frames
            JsonNode arg = root.path("arg");
            String channel = arg.path("channel").asText();
            String instId  = arg.path("instId").asText();
            String action  = root.path("action").asText();

            if (!channel.startsWith("books")) {
                return;
            }

            JsonNode dataArr = root.path("data");
            if (!dataArr.isArray() || dataArr.isEmpty()) return;

            JsonNode data = dataArr.get(0);
            long ts = parseLong(data.path("ts").asText(), System.currentTimeMillis());
            List<List<String>> bids = parseLevels(data.path("bids"));
            List<List<String>> asks = parseLevels(data.path("asks"));

            if ("snapshot".equals(action)) {
                orderBookService.handleSnapshot(instId, bids, asks, ts);
            } else if ("update".equals(action)) {
                orderBookService.handleDelta(instId, bids, asks, ts);
            }

        } catch (Exception e) {
            log.error("Error handling OKX message: {}", e.getMessage(), e);
        }
    }

    private List<List<String>> parseLevels(JsonNode levelsNode) {
        List<List<String>> result = new ArrayList<>();
        if (levelsNode.isArray()) {
            for (JsonNode level : levelsNode) {
                List<String> entry = new ArrayList<>();
                for (JsonNode item : level) {
                    entry.add(item.asText());
                }
                result.add(entry);
            }
        }
        return result;
    }

    private long parseLong(String value, long defaultValue) {
        try { return Long.parseLong(value); }
        catch (Exception e) { return defaultValue; }
    }
}
