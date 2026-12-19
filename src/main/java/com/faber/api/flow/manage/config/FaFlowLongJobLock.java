package com.faber.api.flow.manage.config;

import com.aizuda.bpm.engine.scheduling.JobLock;
import com.faber.core.utils.FaRedisUtils;
import org.redisson.api.RLock;
import org.springframework.stereotype.Component;

/** FlowLong 在扫描提醒和超时任务前取锁，并在处理完成或抛错时释放。 */
@Component
public class FaFlowLongJobLock implements JobLock {

    private final RLock lock;

    public FaFlowLongJobLock(FaRedisUtils redis) {
        this.lock = redis.getLock("flowlong:remind");
    }

    @Override
    public boolean tryLock() {
        // 处理时间取决于待办数量，使用 Redisson 看门狗续租。
        return lock.tryLock();
    }

    @Override
    public void unlock() {
        if (lock.isHeldByCurrentThread()) lock.unlock();
    }
}
