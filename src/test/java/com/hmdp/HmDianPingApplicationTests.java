package com.hmdp;

import com.hmdp.entity.Shop;
import com.hmdp.service.IShopService;
import com.hmdp.service.impl.ShopServiceImpl;
import com.hmdp.utils.RedisWorker;
import org.junit.jupiter.api.Test;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.data.geo.Point;
import org.springframework.data.redis.connection.RedisGeoCommands;
import org.springframework.data.redis.core.StringRedisTemplate;

import javax.annotation.Resource;
import java.time.LocalDate;
import java.time.LocalDateTime;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.concurrent.*;
import java.util.stream.Collectors;


@SpringBootTest
class HmDianPingApplicationTests {
    @Resource
    private ShopServiceImpl shopService;

    @Resource
    private StringRedisTemplate stringRedisTemplate;
    private ExecutorService executors =  Executors.newFixedThreadPool(3);

    @Resource
    RedisWorker redisWorker;
    @Test
    void CacheTest(){
        shopService.setRedisData(1L, LocalDateTime.now().plusSeconds(20L));
    }
    @Test
    void GlobalIDTest() throws InterruptedException {
        CountDownLatch countDownLatch = new CountDownLatch(3);
        long start = System.currentTimeMillis();
        Runnable task = () ->{
            for (int i = 0; i < 100; i++) {
                long order = redisWorker.nextID("order");
                System.out.println(order);
            }
            countDownLatch.countDown();
        };
        for (int i = 0; i < 3; i++) {
            executors.submit(task);
        }
        countDownLatch.await();
        long end = System.currentTimeMillis();
        System.out.println(start-end);

    }
    @Test
    void loadShopData(){
        List<Shop> shopList = shopService.list();
        Map<Long, List<Shop>> shopMap = shopList.stream().collect(Collectors.groupingBy(Shop::getTypeId));

        for (Map.Entry<Long, List<Shop>> entry : shopMap.entrySet()) {
            Long typeId = entry.getKey();
            List<Shop> shops = entry.getValue();
            List<RedisGeoCommands.GeoLocation<String>> locations = new ArrayList<>(shops.size());
            for (Shop shop : shops) {
                locations.add(new RedisGeoCommands.GeoLocation<>(shop.getId().toString(),new Point(shop.getX(),shop.getY())));
            }
            stringRedisTemplate.opsForGeo().add("shop:geo:"+typeId,locations);
        }

    }
}
