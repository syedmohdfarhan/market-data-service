package com.marketdata.websocket;

import com.marketdata.dto.OrderBookDto;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.messaging.simp.SimpMessagingTemplate;
import org.springframework.stereotype.Service;

@Service
public class ClientBroadcastService {

    private static final Logger log = LoggerFactory.getLogger(ClientBroadcastService.class);
    private final SimpMessagingTemplate messagingTemplate;

    public ClientBroadcastService(SimpMessagingTemplate messagingTemplate) {
        this.messagingTemplate = messagingTemplate;
    }

    public void broadcastOrderBook(OrderBookDto dto) {
        String destination = "/topic/orderbook/" + dto.instId();
        messagingTemplate.convertAndSend(destination, dto);
        log.trace("Broadcasted order book for {} to {}", dto.instId(), destination);
    }
}
