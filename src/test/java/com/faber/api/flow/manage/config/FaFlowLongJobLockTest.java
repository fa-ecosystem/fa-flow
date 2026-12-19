package com.faber.api.flow.manage.config;

import com.aizuda.bpm.engine.FlowLongEngine;
import com.aizuda.bpm.engine.TaskService;
import com.aizuda.bpm.engine.core.FlowLongContext;
import com.faber.core.config.scheduler.SchedulerStartupGate;
import com.faber.core.utils.FaRedisUtils;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.condition.EnabledIfEnvironmentVariable;
import org.redisson.Redisson;
import org.redisson.api.RLock;
import org.redisson.api.RedissonClient;
import org.redisson.config.Config;
import org.springframework.test.util.ReflectionTestUtils;

import java.util.UUID;

import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.Mockito.*;

class FaFlowLongJobLockTest {
    private FaFlowLongScheduler scheduler(FaFlowLongJobLock lock, TaskService tasks) {
        var engine = mock(FlowLongEngine.class);
        var context = mock(FlowLongContext.class);
        when(engine.getContext()).thenReturn(context);
        when(context.getTaskService()).thenReturn(tasks);
        var scheduler = new FaFlowLongScheduler(new SchedulerStartupGate());
        scheduler.setFlowLongEngine(engine);
        scheduler.setJobLock(lock);
        return scheduler;
    }

    @Test
    void contentionSkipsScanAndLostOwnershipDoesNotUnlockAnotherNode() {
        var redis = mock(FaRedisUtils.class);
        var lock = mock(RLock.class);
        when(redis.getLock("flowlong:remind")).thenReturn(lock);
        var tasks = mock(TaskService.class);
        var scheduler = scheduler(new FaFlowLongJobLock(redis), tasks);
        when(lock.tryLock()).thenReturn(false, true);
        scheduler.remind();
        verifyNoInteractions(tasks);
        scheduler.remind();
        verify(tasks).getTimeoutOrRemindTasks();
        verify(lock, never()).unlock();
    }

    private FaFlowLongJobLock node(RedissonClient client, String prefix) {
        var redis = new FaRedisUtils();
        ReflectionTestUtils.setField(redis, "redisson", client);
        ReflectionTestUtils.setField(redis, "redisPrefix", prefix);
        return new FaFlowLongJobLock(redis);
    }

    @Test
    @EnabledIfEnvironmentVariable(named = "FA_TEST_REDIS_URL", matches = ".+")
    void secondClientCannotScanUntilFailedScanReleasesLock() {
        var config = new Config();
        config.useSingleServer().setAddress(System.getenv("FA_TEST_REDIS_URL"))
                .setPassword(System.getenv("FA_TEST_REDIS_PASSWORD")).setConnectionMinimumIdleSize(1);
        var a = Redisson.create(config);
        var b = Redisson.create(config);
        try {
            var prefix = "test:flowlong:" + UUID.randomUUID();
            var first = mock(TaskService.class);
            var second = mock(TaskService.class);
            var owner = scheduler(node(a, prefix), first);
            var standby = scheduler(node(b, prefix), second);
            var error = new IllegalStateException("scan failed");
            when(first.getTimeoutOrRemindTasks()).thenAnswer(call -> {
                standby.remind();
                verifyNoInteractions(second);
                throw error;
            });
            assertSame(error, assertThrows(IllegalStateException.class, owner::remind));
            standby.remind();
            verify(second).getTimeoutOrRemindTasks();
            assertFalse(a.getLock(prefix + ":lock:flowlong:remind").isLocked());
        } finally {
            b.shutdown();
            a.shutdown();
        }
    }
}
