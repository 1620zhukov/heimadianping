package com.hmdp;

import com.hmdp.service.IShopService;
import com.hmdp.service.impl.ShopServiceImpl;
import com.hmdp.utils.RedisWorker;
import org.junit.jupiter.api.Test;
import org.springframework.boot.test.context.SpringBootTest;

import javax.annotation.Resource;
import java.time.LocalDate;
import java.time.LocalDateTime;
import java.util.concurrent.*;


@SpringBootTest
class HmDianPingApplicationTests {
    @Resource
    private ShopServiceImpl shopService;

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
}
