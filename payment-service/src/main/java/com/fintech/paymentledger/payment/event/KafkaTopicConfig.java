package com.fintech.paymentledger.payment.event;

import org.apache.kafka.clients.admin.NewTopic;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.kafka.config.TopicBuilder;

@Configuration
public class KafkaTopicConfig {

    /** One topic for all payment events: Kafka only orders records within a partition of a single topic. */
    @Bean
    NewTopic paymentEventsTopic(@Value("${app.kafka.topic}") String name,
                                @Value("${app.kafka.partitions}") int partitions) {
        return TopicBuilder.name(name).partitions(partitions).replicas(1).build();
    }
}

