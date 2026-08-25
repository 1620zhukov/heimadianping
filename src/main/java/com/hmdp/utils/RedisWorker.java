package com.hmdp.utils;

import org.springframework.data.redis.core.StringRedisTemplate;
import org.springframework.stereotype.Component;

import java.time.LocalDate;
import java.time.LocalDateTime;
import java.time.ZoneOffset;
import java.time.format.DateTimeFormatter;

@Component
public class RedisWorker {
    private StringRedisTemplate stringRedisTemplate;
    private static final long startTime = 1787395678L;
    RedisWorker(StringRedisTemplate stringRedisTemplate){
        this.stringRedisTemplate = stringRedisTemplate;
    }

    public long nextID(String keyPre){

        long timeStamp = LocalDateTime.now().toEpochSecond(ZoneOffset.UTC) - startTime;
        LocalDate date = LocalDate.now();
        String dateStr = date.format(DateTimeFormatter.ofPattern("yyyy:MM:dd"));
        long serialNum = stringRedisTemplate.opsForValue().increment("icr:"+keyPre+":"+dateStr);
        return timeStamp<<32|serialNum;

    }



}
