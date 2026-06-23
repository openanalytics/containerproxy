/*
 * ContainerProxy
 *
 * Copyright (C) 2016-2026 Open Analytics
 *
 * ===========================================================================
 *
 * This program is free software: you can redistribute it and/or modify
 * it under the terms of the Apache License as published by
 * The Apache Software Foundation, either version 2 of the License, or
 * (at your option) any later version.
 *
 * This program is distributed in the hope that it will be useful,
 * but WITHOUT ANY WARRANTY; without even the implied warranty of
 * MERCHANTABILITY or FITNESS FOR A PARTICULAR PURPOSE.  See the
 * Apache License for more details.
 *
 * You should have received a copy of the Apache License
 * along with this program.  If not, see <http://www.apache.org/licenses/>
 */
package eu.openanalytics.containerproxy;

import eu.openanalytics.containerproxy.backend.dispatcher.proxysharing.Seat;
import eu.openanalytics.containerproxy.backend.dispatcher.proxysharing.store.DelegateProxy;
import eu.openanalytics.containerproxy.event.BridgeableEvent;
import eu.openanalytics.containerproxy.model.Views;
import eu.openanalytics.containerproxy.model.runtime.Proxy;
import eu.openanalytics.containerproxy.model.store.IHeartbeatStore;
import eu.openanalytics.containerproxy.model.store.IProxyStore;
import eu.openanalytics.containerproxy.model.store.redis.RedisHeartbeatStore;
import eu.openanalytics.containerproxy.model.store.redis.RedisProxyStore;
import eu.openanalytics.containerproxy.service.AccessControlEvaluationService;
import eu.openanalytics.containerproxy.service.IdentifierService;
import eu.openanalytics.containerproxy.service.RedisEventBridge;
import eu.openanalytics.containerproxy.service.leader.GlobalEventLoopService;
import eu.openanalytics.containerproxy.service.leader.ILeaderService;
import eu.openanalytics.containerproxy.service.leader.redis.RedisCheckLatestConfigService;
import eu.openanalytics.containerproxy.service.leader.redis.RedisLeaderService;
import eu.openanalytics.containerproxy.service.portallocator.redis.RedisPortAllocator;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.boot.data.redis.autoconfigure.DataRedisAutoConfiguration;
import org.springframework.context.ApplicationEventPublisher;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.context.annotation.Import;
import org.springframework.data.redis.connection.RedisConnectionFactory;
import org.springframework.data.redis.core.RedisTemplate;
import org.springframework.data.redis.listener.ChannelTopic;
import org.springframework.data.redis.listener.RedisMessageListenerContainer;
import org.springframework.data.redis.listener.adapter.MessageListenerAdapter;
import org.springframework.data.redis.serializer.GenericToStringSerializer;
import org.springframework.data.redis.serializer.Jackson2JsonRedisSerializer;
import org.springframework.data.redis.serializer.JacksonJsonRedisSerializer;
import org.springframework.data.redis.serializer.StringRedisSerializer;
import org.springframework.integration.leader.event.DefaultLeaderEventPublisher;
import org.springframework.integration.redis.util.RedisLockRegistry;
import org.springframework.integration.support.leader.LockRegistryLeaderInitiator;
import org.springframework.integration.support.locks.LockRegistry;
import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.security.oauth2.client.OAuth2AuthorizedClient;

import jakarta.inject.Inject;
import tools.jackson.databind.ObjectMapper;
import tools.jackson.databind.json.JsonMapper;

@Configuration
@ConditionalOnProperty(name = "proxy.store-mode", havingValue = "Redis")
@Import(DataRedisAutoConfiguration.class)
public class RedisStoreConfiguration {

    @Inject
    private RedisConnectionFactory connectionFactory;

    @Inject
    private IdentifierService identifierService;

    @Inject
    private ApplicationEventPublisher applicationEventPublisher;
    private RedisLockRegistry redisLockRegistry;

    // Store beans

    @Bean
    public IProxyStore proxyStore(AccessControlEvaluationService accessControlEvaluationService) {
        return new RedisProxyStore(accessControlEvaluationService);
    }

    @Bean
    public IHeartbeatStore heartbeatStore() {
        return new RedisHeartbeatStore();
    }

    @Bean
    public RedisLeaderService leaderService() {
        return new RedisLeaderService();
    }

    @Bean
    public RedisCheckLatestConfigService checkLatestLeaderService(IdentifierService identifierService,
                                                                  LockRegistryLeaderInitiator lockRegistryLeaderInitiator,
                                                                  RedisTemplate<String, Long> redisTemplate,
                                                                  GlobalEventLoopService globalEventLoop,
                                                                  ILeaderService leaderService) {
        return new RedisCheckLatestConfigService(identifierService, lockRegistryLeaderInitiator, redisTemplate, globalEventLoop, leaderService);
    }

    @Bean
    public RedisPortAllocator portAllocator(RedisTemplate<String, RedisPortAllocator.PortList> portRedisTemplate,
                                            IdentifierService identifierService) {
        return new RedisPortAllocator(portRedisTemplate, identifierService);
    }

    // Beans used internally by Redis store

    @Bean
    public LockRegistry lockRegistry() {
        redisLockRegistry = new RedisLockRegistry(connectionFactory, "shinyproxy_" + identifierService.realmId + "__locks");
        return redisLockRegistry;
    }

    @Scheduled(fixedDelay = 5000)
    private void cleanObsolete() {
        if (redisLockRegistry != null) {
            redisLockRegistry.expireUnusedOlderThan(5000);
        }
    }

    @Bean
    public RedisTemplate<String, Proxy> proxyRedisTemplate(RedisConnectionFactory connectionFactory) {
        RedisTemplate<String, Proxy> template = new RedisTemplate<>();
        template.setConnectionFactory(connectionFactory);

        JsonMapper om = JsonMapper.builder().defaultSerializationView(Views.Internal.class).build();
        JacksonJsonRedisSerializer<Proxy> jackson2JsonRedisSerializer = new JacksonJsonRedisSerializer<>(om, Proxy.class);

        template.setKeySerializer(new StringRedisSerializer());
        template.setHashKeySerializer(new StringRedisSerializer());
        template.setValueSerializer(jackson2JsonRedisSerializer);
        template.setHashValueSerializer(jackson2JsonRedisSerializer);

        return template;
    }

    @Bean
    public RedisTemplate<String, Long> heartbeatsRedisTemplate(RedisConnectionFactory connectionFactory) {
        RedisTemplate<String, Long> template = new RedisTemplate<>();
        template.setConnectionFactory(connectionFactory);

        template.setKeySerializer(new StringRedisSerializer());
        template.setHashKeySerializer(new StringRedisSerializer());
        template.setValueSerializer(new GenericToStringSerializer<>(Long.class));
        template.setHashValueSerializer(new GenericToStringSerializer<>(Long.class));

        return template;
    }

    @Bean
    public LockRegistryLeaderInitiator leaderInitiator(ApplicationEventPublisher applicationEventPublisher) {
        LockRegistryLeaderInitiator initiator = new LockRegistryLeaderInitiator(lockRegistry(), leaderService());
        initiator.setLeaderEventPublisher(new DefaultLeaderEventPublisher(applicationEventPublisher));
        return initiator;
    }

    @Bean
    public ChannelTopic topic() {
        return new ChannelTopic("shinyproxy_" + identifierService.realmId + "__events");
    }

    @Bean
    public RedisTemplate<String, BridgeableEvent> eventRedisTemplate(RedisConnectionFactory connectionFactory) {
        return createRedisTemplate(connectionFactory, BridgeableEvent.class);
    }

    @Bean
    public RedisEventBridge redisEventBridge(RedisTemplate<String, BridgeableEvent> eventRedisTemplate) {
        return new RedisEventBridge(
            eventRedisTemplate,
            topic(),
            applicationEventPublisher);
    }

    @Bean
    public RedisMessageListenerContainer redisContainer(RedisEventBridge redisEventBridge) {
        RedisMessageListenerContainer container = new RedisMessageListenerContainer();
        container.setConnectionFactory(connectionFactory);
        container.addMessageListener(new MessageListenerAdapter(redisEventBridge), topic());
        return container;
    }

    @Bean
    public RedisTemplate<String, RedisPortAllocator.PortList> portRedisTemplate(RedisConnectionFactory connectionFactory) {
        return createRedisTemplate(connectionFactory, RedisPortAllocator.PortList.class);
    }

    @Bean
    public RedisTemplate<String, OAuth2AuthorizedClient> oAuth2AuthorizedClientRedisTemplate(RedisConnectionFactory connectionFactory) {
        RedisTemplate<String, OAuth2AuthorizedClient> template = new RedisTemplate<>();
        template.setConnectionFactory(connectionFactory);
        return template;
    }

    @Bean
    public RedisTemplate<String, Seat> seatsTemplate(RedisConnectionFactory connectionFactory) {
        return createRedisTemplate(connectionFactory, Seat.class);
    }

    @Bean
    public RedisTemplate<String, DelegateProxy> delegateProxyTemplate(RedisConnectionFactory connectionFactory) {
        return createRedisTemplate(connectionFactory, DelegateProxy.class);
    }

    private <K, V> RedisTemplate<K, V> createRedisTemplate(RedisConnectionFactory connectionFactory, Class<V> clazz) {
        RedisTemplate<K, V> template = new RedisTemplate<>();
        template.setConnectionFactory(connectionFactory);

        ObjectMapper om = new ObjectMapper();

        JacksonJsonRedisSerializer<V> jackson2JsonRedisSerializer = new JacksonJsonRedisSerializer<>(om, clazz);
        template.setKeySerializer(new StringRedisSerializer());
        template.setHashKeySerializer(new StringRedisSerializer());
        template.setValueSerializer(jackson2JsonRedisSerializer);
        template.setHashValueSerializer(jackson2JsonRedisSerializer);

        return template;
    }

}
