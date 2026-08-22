package com.hmdp.utils;

import cn.hutool.core.lang.func.Func;
import cn.hutool.core.util.BooleanUtil;
import cn.hutool.core.util.StrUtil;
import cn.hutool.json.JSONObject;
import cn.hutool.json.JSONUtil;
import com.hmdp.entity.RedisData;
import com.hmdp.entity.Shop;
import org.springframework.data.redis.core.StringRedisTemplate;
import org.springframework.stereotype.Component;

import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.TimeUnit;
import java.time.LocalDateTime;
import java.util.function.Function;

@Component
public class CacheClient {

    private StringRedisTemplate stringRedisTemplate;
    private static final Long CACHE_NULL_TTL = 2L;

    private static final String  LOCK_SHOP_KEY = "lock:key:";
    private static final ExecutorService CACHE_REBUILD_EXECUTOR = Executors.newFixedThreadPool(10);

    CacheClient(StringRedisTemplate stringRedisTemplate){
        this.stringRedisTemplate = stringRedisTemplate;
    }
    public void set(String key,Object value,Long time,TimeUnit unit){
        stringRedisTemplate.opsForValue().set(key, JSONUtil.toJsonStr(value),time,unit);
    }
    public void setWithLogicalExpire(String key,Object value,Long time,TimeUnit unit){
        RedisData redisData = new RedisData();
        redisData.setData(value);
        redisData.setExpiredTime(LocalDateTime.now().plusSeconds(unit.toSeconds(time)));
        stringRedisTemplate.opsForValue().set(key, JSONUtil.toJsonStr(redisData));
    }
    public <R,ID> R queryShopByIdWithLogicExpiredTime(String keyPre, ID id, Class<R> type, Function<ID,R> getFromDataBase,Long time,TimeUnit unit) {
        String str = stringRedisTemplate.opsForValue().get(RedisConstants.CACHE_SHOP_KEY + id);
        //1. 查询商铺缓存，未命中则返回空
        if(StrUtil.isBlank(str)){
            return null;
        }
        RedisData redisData = getRedisData(keyPre,id);
        R r = JSONUtil.toBean((JSONObject)redisData.getData(),type);
        //2. 若不为空则判断是否过了逻辑有效期，未过则直接返回缓存中的有效数据
        if(!LocalDateTime.now().isAfter(redisData.getExpiredTime())){
            return r;
        }
        //3. 若已经过期那么就获取锁来新建线程重新构建缓存数据
        if(setLock(LOCK_SHOP_KEY+id)){
            redisData = getRedisData(keyPre,id);
            //3.1 二次判断是否获取锁后缓存已经更新了，防止缓存重复写
            if(!LocalDateTime.now().isAfter(redisData.getExpiredTime())){
                r = JSONUtil.toBean((JSONObject)redisData.getData(),type);
                removeLock(LOCK_SHOP_KEY+id);
                return r;
            }
            //3.2 新建线程提交任务新建逻辑有效期，新线程缓存构建完成后释放锁
            CACHE_REBUILD_EXECUTOR.submit(()->{
                try {
                    Thread.sleep(200);
                    R r1 = getFromDataBase.apply(id);
                    this.setWithLogicalExpire(keyPre+id,r1,time,unit);
                } catch (InterruptedException e) {
                    throw new RuntimeException(e);
                }finally {
                    removeLock(LOCK_SHOP_KEY+id);
                }

            });
        }
        return r;
    }
    private <ID> RedisData getRedisData(String keyPre,ID id){
        String redisDataStr = stringRedisTemplate.opsForValue().get(keyPre + id);
        return JSONUtil.toBean(redisDataStr,RedisData.class);
    }
    private boolean setLock(String key){
        Boolean lock = stringRedisTemplate.opsForValue().setIfAbsent(key, "1", 10L, TimeUnit.SECONDS);
        return BooleanUtil.isTrue(lock);
    }
    private void removeLock(String key){
        stringRedisTemplate.delete(key);
    }
    public <R,ID> R queryShopByIdWithPassThrough(String keyPre, ID id, Class<R> type, Function<ID,R> getFromDataBase,Long time,TimeUnit unit) {
        //1. 获取缓存中数据判断是否命中的数据是真实的value，而不是为了防止缓存击透赋予的""
        String shopStr = stringRedisTemplate.opsForValue().get(keyPre + id);
        //2. 若是真实值则直接返回
        if(StrUtil.isNotBlank(shopStr)){
            R r = JSONUtil.toBean(shopStr, type);
            return r;
        }
        //3. 若不为真实值则返回空
        if(shopStr!=null){
            return null;
        }
        R r = getFromDataBase.apply(id);
        //4. 若数据库中也没有该数据则为了防止恶意请求导致缓存击透，从而将该请求对应的缓存中的key赋值为""
        if(r == null){
            this.set(keyPre+id,"",CACHE_NULL_TTL, TimeUnit.MINUTES);
            return null;
        }
        this.set(keyPre+id,JSONUtil.toJsonStr(r),time, unit);
        return r;
    }
}
