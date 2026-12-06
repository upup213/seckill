package com.seckilllab.common.config;

import org.springframework.amqp.core.Binding;
import org.springframework.amqp.core.BindingBuilder;
import org.springframework.amqp.core.DirectExchange;
import org.springframework.amqp.core.Queue;
import org.springframework.amqp.core.QueueBuilder;
import org.springframework.amqp.rabbit.connection.ConnectionFactory;
import org.springframework.amqp.rabbit.core.RabbitTemplate;
import org.springframework.amqp.support.converter.Jackson2JsonMessageConverter;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;

/**
 * RabbitMQ JSON 消息转换与超时关单延迟队列配置。
 */
@Configuration
public class RabbitConfig {

    /**
     * 超时关单：延迟队列收到消息后按消息级 TTL 过期，死信路由到关单队列。
     */
    public static final String ORDER_CLOSE_DELAY_EXCHANGE = "seckill.order.close.delay.exchange";
    public static final String ORDER_CLOSE_DELAY_QUEUE = "seckill.order.close.delay.queue";
    public static final String ORDER_CLOSE_DELAY_ROUTING_KEY = "seckill.order.close.delay";
    public static final String ORDER_CLOSE_QUEUE = "seckill.order.close.queue";
    public static final String ORDER_CLOSE_DLQ = "seckill.order.close.dlq";

    /**
     * 异步建单：请求线程投递，消费者建单；消费失败超限转死信。
     */
    public static final String ORDER_CREATE_EXCHANGE = "seckill.order.create.exchange";
    public static final String ORDER_CREATE_QUEUE = "seckill.order.create.queue";
    public static final String ORDER_CREATE_ROUTING_KEY = "seckill.order.create";
    public static final String ORDER_CREATE_DLQ = "seckill.order.create.dlq";

    /**
     * 消息头透传的 traceId，用于把请求线程与消费者日志串起来。
     */
    public static final String TRACE_ID_HEADER = "traceId";

    @Bean
    public Jackson2JsonMessageConverter jackson2JsonMessageConverter() {
        return new Jackson2JsonMessageConverter();
    }

    @Bean
    public DirectExchange orderCloseDelayExchange() {
        return new DirectExchange(ORDER_CLOSE_DELAY_EXCHANGE, true, false);
    }

    @Bean
    public Queue orderCloseDelayQueue() {
        return QueueBuilder.durable(ORDER_CLOSE_DELAY_QUEUE)
                .deadLetterExchange("")
                .deadLetterRoutingKey(ORDER_CLOSE_QUEUE)
                .build();
    }

    @Bean
    public Binding orderCloseDelayBinding(Queue orderCloseDelayQueue,
                                          DirectExchange orderCloseDelayExchange) {
        return BindingBuilder.bind(orderCloseDelayQueue)
                .to(orderCloseDelayExchange)
                .with(ORDER_CLOSE_DELAY_ROUTING_KEY);
    }

    /**
     * 关单队列：消费失败 NACK 不重回队列，转入死信队列。
     */
    @Bean
    public Queue orderCloseQueue() {
        return QueueBuilder.durable(ORDER_CLOSE_QUEUE)
                .deadLetterExchange("")
                .deadLetterRoutingKey(ORDER_CLOSE_DLQ)
                .build();
    }

    @Bean
    public Queue orderCloseDeadLetterQueue() {
        return QueueBuilder.durable(ORDER_CLOSE_DLQ).build();
    }

    @Bean
    public DirectExchange orderCreateExchange() {
        return new DirectExchange(ORDER_CREATE_EXCHANGE, true, false);
    }

    @Bean
    public Queue orderCreateQueue() {
        return QueueBuilder.durable(ORDER_CREATE_QUEUE)
                .deadLetterExchange("")
                .deadLetterRoutingKey(ORDER_CREATE_DLQ)
                .build();
    }

    @Bean
    public Binding orderCreateBinding(Queue orderCreateQueue,
                                      DirectExchange orderCreateExchange) {
        return BindingBuilder.bind(orderCreateQueue)
                .to(orderCreateExchange)
                .with(ORDER_CREATE_ROUTING_KEY);
    }

    @Bean
    public Queue orderCreateDeadLetterQueue() {
        return QueueBuilder.durable(ORDER_CREATE_DLQ).build();
    }

    @Bean
    public RabbitTemplate rabbitTemplate(ConnectionFactory connectionFactory,
                                         Jackson2JsonMessageConverter messageConverter) {
        RabbitTemplate template = new RabbitTemplate(connectionFactory);
        template.setMessageConverter(messageConverter);
        return template;
    }
}
