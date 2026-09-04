package com.hmdp.service.impl;

import cn.hutool.core.util.BooleanUtil;
import cn.hutool.core.util.StrUtil;
import cn.hutool.json.JSONObject;
import cn.hutool.json.JSONUtil;
import com.baomidou.mybatisplus.extension.conditions.query.QueryChainWrapper;
import com.baomidou.mybatisplus.extension.plugins.pagination.Page;
import com.hmdp.dto.Result;
import com.hmdp.entity.RedisData;
import com.hmdp.entity.Shop;
import com.hmdp.mapper.ShopMapper;
import com.hmdp.service.IShopService;
import com.baomidou.mybatisplus.extension.service.impl.ServiceImpl;
import com.hmdp.utils.CacheClient;
import com.hmdp.utils.RedisConstants;
import com.hmdp.utils.SystemConstants;
import org.springframework.data.geo.Distance;
import org.springframework.data.geo.GeoResult;
import org.springframework.data.geo.GeoResults;
import org.springframework.data.redis.connection.RedisGeoCommands;
import org.springframework.data.redis.core.StringRedisTemplate;
import org.springframework.data.redis.domain.geo.GeoReference;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import javax.annotation.Resource;
import java.time.LocalDateTime;
import java.util.*;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.TimeUnit;
import java.util.function.Function;

/**
 * <p>
 *  服务实现类
 * </p>
 *
 * @author 虎哥
 * @since 2021-12-22
 */
@Service
public class ShopServiceImpl extends ServiceImpl<ShopMapper, Shop> implements IShopService {
    @Resource
    private StringRedisTemplate stringRedisTemplate;
    @Resource
    private CacheClient cacheClient;
    private static final ExecutorService CACHE_REBUILD_EXECUTOR = Executors.newFixedThreadPool(10);
    //解决缓存击穿
    @Override
    public Result queryShopById(Long id) {
 //       Shop shop = queryShopByIdWithLogicExpiredTime(id);
//        Shop shop = queryShopByIdWithNull(id);
//        Shop shop = queryShopByIdWithCacheThrough(id);
        Shop shop = cacheClient.queryShopByIdWithLogicExpiredTime(RedisConstants.CACHE_SHOP_KEY, id, Shop.class,
                id2 -> getById(id2), 30L,TimeUnit.MINUTES);
        if(shop == null){
            return Result.fail("商铺不存在");
        }
        return Result.ok(shop);
    }
    public Shop queryShopByIdWithCacheThrough(Long id){
        //1. 从缓存获取数据,若存在直接返回
        String shopStr = stringRedisTemplate.opsForValue().get(RedisConstants.CACHE_SHOP_KEY + id);
        Shop shop = null;
        if(StrUtil.isNotBlank(shopStr)){
            shop= JSONUtil.toBean(shopStr, Shop.class);
            return shop;
        }
        //2. 若获取到的数据为空字符串或者"\r\n"之类的则直接返回null（这是新建的缓存数据来防止缓存击透）
        if(shopStr!=null){
            return null;
        }
        //3. 若获取到的数据为空那就说明缓存中没有对应的数据，那么就需要进行缓存重建，而为了防止缓存击穿问题，就需要引入互斥锁
        try {
            //4. 如果没有获取到互斥锁，那么线程就休息一段时间后递归查询缓存中是否出现了对应的数据。从而防止多个线程同时向数据库发送请求
            if(!setLock(RedisConstants.LOCK_SHOP_KEY+id)){
                Thread.sleep(50);
                return queryShopByIdWithCacheThrough(id);
            }
            //5. 如果获取到了互斥锁，那么就直接从数据库中读取所需数据并将其写入缓存
            shop = getById(id);
            Thread.sleep(200);
            //5.1 如果为空，那么就说明数据库中没有该数据，为了防止恶意的请求数据库造成缓存击透因此将该申请的数据key写入到redis中并将值置为""
            if(shop == null){
                stringRedisTemplate.opsForValue().set(RedisConstants.CACHE_SHOP_KEY+id,"",RedisConstants.CACHE_NULL_TTL, TimeUnit.MINUTES);
                return null;
            }
            //5.2 不为空则证明数据库中有该数据，那么直接将其写入到缓存并释放互斥锁
            stringRedisTemplate.opsForValue().set(RedisConstants.CACHE_SHOP_KEY+id,JSONUtil.toJsonStr(shop),30L, TimeUnit.MINUTES);

        } catch (InterruptedException e) {
            throw new RuntimeException(e);
        } finally {
            removeLock(RedisConstants.LOCK_SHOP_KEY+id);
        }
        return shop;
    }
    //防止缓存击穿
    public Shop queryShopByIdWithLogicExpiredTime(Long id) {
        String shopStr = stringRedisTemplate.opsForValue().get(RedisConstants.CACHE_SHOP_KEY + id);
        //1. 查询商铺缓存，未命中则返回空
        if(StrUtil.isBlank(shopStr)){
            return null;
        }
        RedisData redisData = getRedisData(id);
        Shop shop = JSONUtil.toBean((JSONObject)redisData.getData(),Shop.class);
        //2. 若不为空则判断是否过了逻辑有效期，未过则直接返回缓存中的有效数据
        if(!LocalDateTime.now().isAfter(redisData.getExpiredTime())){
            return shop;
        }
        //3. 若已经过期那么就获取锁来新建线程重新构建缓存数据
        if(setLock(RedisConstants.LOCK_SHOP_KEY+id)){
            redisData = getRedisData(id);
            //3.1 二次判断是否获取锁后缓存已经更新了，防止缓存重复写
            if(!LocalDateTime.now().isAfter(redisData.getExpiredTime())){
                shop = (Shop)redisData.getData();
                removeLock(RedisConstants.LOCK_SHOP_KEY+id);
                return shop;
            }
            //3.2 新建线程提交任务新建逻辑有效期，新线程缓存构建完成后释放锁
            CACHE_REBUILD_EXECUTOR.submit(()->{
                try {
                    Thread.sleep(200);
                    setRedisData(id,LocalDateTime.now().plusSeconds(20));
                } catch (InterruptedException e) {
                    throw new RuntimeException(e);
                }finally {
                    removeLock(RedisConstants.LOCK_SHOP_KEY+id);
                }

            });
        }
        return shop;
    }
    public void setRedisData(Long id,LocalDateTime expiredTime){
        Shop shop = getById(id);
        RedisData redisData = new RedisData();
        redisData.setData(shop);
        redisData.setExpiredTime(expiredTime);
        stringRedisTemplate.opsForValue().set(RedisConstants.CACHE_SHOP_KEY + id,JSONUtil.toJsonStr(redisData));
    }
    private RedisData getRedisData(Long id){
        String redisDataStr = stringRedisTemplate.opsForValue().get(RedisConstants.CACHE_SHOP_KEY + id);
        return JSONUtil.toBean(redisDataStr,RedisData.class);
    }
    //解决缓存穿透
    public Shop queryShopByIdWithNull(Long id) {
        //1. 获取缓存中数据判断是否命中的数据是真实的value，而不是为了防止缓存击透赋予的""
        String shopStr = stringRedisTemplate.opsForValue().get(RedisConstants.CACHE_SHOP_KEY + id);
        //2. 若是真实值则直接返回
        if(StrUtil.isNotBlank(shopStr)){
            Shop shop = JSONUtil.toBean(shopStr, Shop.class);
            return shop;
        }
        //3. 若不为真实值则返回空
        if(shopStr!=null){
            return null;
        }
        Shop shop = getById(id);
        //4. 若数据库中也没有该数据则为了防止恶意请求导致缓存击透，从而将该请求对应的缓存中的key赋值为""
        if(shop == null){
            stringRedisTemplate.opsForValue().set(RedisConstants.CACHE_SHOP_KEY+id,"",RedisConstants.CACHE_NULL_TTL, TimeUnit.MINUTES);
            return null;
        }
        stringRedisTemplate.opsForValue().set(RedisConstants.CACHE_SHOP_KEY+id,JSONUtil.toJsonStr(shop),30L, TimeUnit.MINUTES);
        return shop;
    }
    private boolean setLock(String key){
        Boolean lock = stringRedisTemplate.opsForValue().setIfAbsent(key, "1", 10L, TimeUnit.SECONDS);
        return BooleanUtil.isTrue(lock);
    }
    private void removeLock(String key){
        stringRedisTemplate.delete(key);
    }
    @Transactional
    @Override
    public Result updateShop(Shop shop) {
        Long id = shop.getId();
        if(id==null){
            return Result.fail("商铺不存在");
        }
        updateById(shop);
        stringRedisTemplate.delete(RedisConstants.CACHE_SHOP_KEY + id);
        return Result.ok();
    }

    @Override
    public Result queryShopByName(Integer typeId, Integer current, Double x, Double y) {
        if(x == null || y==null){
            // 根据类型分页查询
            Page<Shop> page = query()
                    .eq("type_id", typeId)
                    .page(new Page<>(current, SystemConstants.MAX_PAGE_SIZE));
            return Result.ok(page.getRecords());
        }
        Integer from = (current-1) * SystemConstants.MAX_PAGE_SIZE;
        Integer end = current * SystemConstants.MAX_PAGE_SIZE;

        GeoResults<RedisGeoCommands.GeoLocation<String>> results = stringRedisTemplate.opsForGeo().search(
                "shop:geo:" + typeId,
                GeoReference.fromCoordinate(x, y),
                new Distance(5000),
                RedisGeoCommands.GeoSearchCommandArgs.newGeoSearchArgs().includeDistance().limit(end));
        if(results==null){
            return Result.ok();
        }
        List<GeoResult<RedisGeoCommands.GeoLocation<String>>> content = results.getContent();
        if(content.size()<from){
            return Result.ok(Collections.emptyList());
        }
        List<Long> shopList = new ArrayList<>(content.size());
        Map<String,Distance> map = new HashMap<>(content.size());
        content.stream().skip(from).forEach(geoLocationGeoResult ->{
            shopList.add(Long.valueOf(geoLocationGeoResult.getContent().getName()));
            map.put(geoLocationGeoResult.getContent().getName(),geoLocationGeoResult.getDistance());
        });
        String join = StrUtil.join(",", shopList);
        List<Shop> shops = query().in("id", shopList).last("order by field(id," + join + ")").list();
        for (Shop shop : shops) {
            shop.setDistance(map.get(shop.getId().toString()).getValue());
        }
        return Result.ok(shops);
    }
}
