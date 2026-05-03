package com.hexaware.service;

import com.fasterxml.jackson.core.JsonProcessingException;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.hexaware.dto.InventoryChangeEvent;
import lombok.extern.slf4j.Slf4j;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.stereotype.Service;
import software.amazon.awssdk.services.sqs.SqsClient;
import software.amazon.awssdk.services.sqs.model.SendMessageRequest;
import software.amazon.awssdk.services.sqs.model.SendMessageResponse;

@Service
@Slf4j
public class InventoryEventPublisher {
    
    private final SqsClient sqsClient;
    private final ObjectMapper objectMapper;
    private final String queueName;
    
    public InventoryEventPublisher(SqsClient sqsClient, 
                                 ObjectMapper objectMapper,
                                 @Value("${inventory.sqs.queue-name}") String queueName) {
        this.sqsClient = sqsClient;
        this.objectMapper = objectMapper;
        this.queueName = queueName;
    }
    
    /**
     * Publishes inventory change event to SQS
     */
    public void publishInventoryChangeEvent(InventoryChangeEvent event) {
        try {
            String messageBody = objectMapper.writeValueAsString(event);
            
            SendMessageRequest sendMessageRequest = SendMessageRequest.builder()
                .queueUrl(queueName)
                .messageBody(messageBody)
                .messageGroupId("inventory-changes") // For FIFO queues
                .messageDeduplicationId(event.getEventId())
                .build();
            
            SendMessageResponse response = sqsClient.sendMessage(sendMessageRequest);
            
            log.info("Successfully published inventory change event to SQS. MessageId: {}, EventType: {}, ProductId: {}", 
                    response.messageId(), event.getEventType(), event.getProductId());
                    
        } catch (JsonProcessingException e) {
            log.error("Failed to serialize inventory change event: {}", e.getMessage(), e);
            throw new RuntimeException("Failed to publish inventory change event", e);
        } catch (Exception e) {
            log.error("Failed to publish inventory change event to SQS: {}", e.getMessage(), e);
            throw new RuntimeException("Failed to publish inventory change event", e);
        }
    }
}