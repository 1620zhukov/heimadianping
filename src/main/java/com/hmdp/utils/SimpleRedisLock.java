package com.hmdp.utils;

import cn.hutool.core.util.BooleanUtil;
import org.springframework.core.io.ClassPathResource;
import org.springframework.data.redis.core.StringRedisTemplate;
import org.springframework.data.redis.core.script.DefaultRedisScript;
import org.springframework.stereotype.Component;

import javax.annotation.Resource;
import java.util.Collections;
import java.util.UUID;
import java.util.concurrent.TimeUnit;

public class SimpleRedisLock implements ILock{
    private StringRedisTemplate stringRedisTemplate;

    private String name;
    private static final String ID_PREFIX = UUID.randomUUID().toString();
    private static final DefaultRedisScript<Long> UNLOCK_SCRIPT;
    static {
        UNLOCK_SCRIPT = new DefaultRedisScript<>();
        UNLOCK_SCRIPT.setLocation(new ClassPathResource("unlock.lua"));
        UNLOCK_SCRIPT.setResultType(Long.class);
    }
    public SimpleRedisLock(String name, StringRedisTemplate stringRedisTemplate){
        this.name = name;
        this.stringRedisTemplate = stringRedisTemplate;
    }
    public boolean tryLock(long timeSec){
        String threadID = Thread.currentThread().getId()+"-"+ID_PREFIX;
        Boolean setSuccess = stringRedisTemplate.opsForValue().setIfAbsent("lock:" + name + ":" + UserHolder.getUser().getId(), threadID, timeSec, TimeUnit.MILLISECONDS);
        return BooleanUtil.isTrue(setSuccess);
    }
    public void unLock(){
        stringRedisTemplate.execute(UNLOCK_SCRIPT, Collections.singletonList("lock:"+name+":"+UserHolder.getUser().getId()),Thread.currentThread().getId()+"-"+ID_PREFIX);
    }
}
