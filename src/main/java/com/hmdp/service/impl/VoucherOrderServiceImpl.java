package com.hmdp.service.impl;

import cn.hutool.core.bean.BeanUtil;
import com.hmdp.dto.Result;
import com.hmdp.entity.SeckillVoucher;
import com.hmdp.entity.Voucher;
import com.hmdp.entity.VoucherOrder;
import com.hmdp.mapper.VoucherOrderMapper;
import com.hmdp.service.ISeckillVoucherService;
import com.hmdp.service.IVoucherOrderService;
import com.baomidou.mybatisplus.extension.service.impl.ServiceImpl;
import com.hmdp.service.IVoucherService;
import com.hmdp.utils.RedisWorker;
import com.hmdp.utils.SimpleRedisLock;
import com.hmdp.utils.UserHolder;
import edu.emory.mathcs.backport.java.util.concurrent.ExecutorService;
import edu.emory.mathcs.backport.java.util.concurrent.Executors;
import io.lettuce.core.XReadArgs;
import org.redisson.api.RLock;
import org.redisson.api.RedissonClient;
import org.springframework.aop.framework.AopContext;
import org.springframework.beans.BeanUtils;
import org.springframework.core.io.ClassPathResource;
import org.springframework.data.redis.connection.stream.*;
import org.springframework.data.redis.core.RedisTemplate;
import org.springframework.data.redis.core.StringRedisTemplate;
import org.springframework.data.redis.core.script.DefaultRedisScript;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import javax.annotation.PostConstruct;
import javax.annotation.Resource;
import java.time.Duration;
import java.time.LocalDateTime;
import java.util.Collections;
import java.util.List;
import java.util.Map;
import java.util.concurrent.ArrayBlockingQueue;
import java.util.concurrent.BlockingQueue;
import java.util.concurrent.TimeUnit;

/**
 * <p>
 *  服务实现类
 * </p>
 *
 * @author 虎哥
 * @since 2021-12-22
 */
@Service
public class VoucherOrderServiceImpl extends ServiceImpl<VoucherOrderMapper, VoucherOrder> implements IVoucherOrderService {

    private static final DefaultRedisScript<Long> SECKILL_SCRPIT;

    static {
        SECKILL_SCRPIT = new DefaultRedisScript<>();
        SECKILL_SCRPIT.setLocation(new ClassPathResource("seckill.lua"));
        SECKILL_SCRPIT.setResultType(Long.class);
    }

    @Resource
    private IVoucherService voucherService;
    @Resource
    private ISeckillVoucherService seckillVoucherService;
    @Resource
    private RedisWorker redisWorker;
    @Resource
    private StringRedisTemplate stringRedisTemplate;
    @Resource
    private RedissonClient redissonClient;

    private BlockingQueue<VoucherOrder> voucherOrders = new ArrayBlockingQueue<>(1024*1024);

    private ExecutorService executorService = Executors.newSingleThreadExecutor();


    private IVoucherOrderService proxy;

    @PostConstruct
    private void init(){
        executorService.submit(new VoucherHandler());
    }
//    public class VoucherHandler implements Runnable{
//        @Override
//        public void run() {
//            while (true) {
//                try {
//                    List<MapRecord<String, Object, Object>> records = stringRedisTemplate.opsForStream().read(Consumer.from("g1", "c1"),
//                            StreamReadOptions.empty().count(1).block(Duration.ofSeconds(2)),
//                            StreamOffset.create("stream.orders", ReadOffset.lastConsumed()));
//                    if(records == null||records.isEmpty()){
//                        continue;
//                    }
//                    MapRecord<String, Object, Object> entries = records.get(0);
//                    Map<Object, Object> value = entries.getValue();
//                    VoucherOrder voucherOrder = BeanUtil.fillBeanWithMap(value, new VoucherOrder(), true);
//                    proxy.createVoucherOrder(voucherOrder);
//                    stringRedisTemplate.opsForStream().acknowledge("stream.orders","g1",entries.getId());
//                } catch (Exception e) {
//                    handlerException();
//                    throw new RuntimeException(e);
//                }
//            }
//        }
//
//        private void handlerException() {
//            while (true) {
//                try {
//                    List<MapRecord<String, Object, Object>> records = stringRedisTemplate.opsForStream().read(Consumer.from("g1", "c1"),
//                            StreamReadOptions.empty().count(1).block(Duration.ofSeconds(2)),
//                            StreamOffset.create("stream.orders", ReadOffset.from("0")));
//                    if(records == null||records.isEmpty()){
//                        break;
//                    }
//                    MapRecord<String, Object, Object> entries = records.get(0);
//                    Map<Object, Object> value = entries.getValue();
//                    VoucherOrder voucherOrder = BeanUtil.fillBeanWithMap(value, new VoucherOrder(), true);
//                    proxy.createVoucherOrder(voucherOrder);
//                    stringRedisTemplate.opsForStream().acknowledge("stream.orders","g1",entries.getId());
//                } catch (Exception e) {
//                    log.error("处理pendding-list订单异常",e);
//                    try {
//                        Thread.sleep(20);
//                    } catch (InterruptedException ex) {
//                        throw new RuntimeException(ex);
//                    }
//                }
//            }
//        }
//    }
    public class VoucherHandler implements Runnable{
        @Override
        public void run() {
            while (true) {
                try {
                    VoucherOrder voucherOrder = voucherOrders.take();
                    proxy.createVoucherOrder(voucherOrder);
                } catch (InterruptedException e) {
                    throw new RuntimeException(e);
                }
            }
        }
    }

    @Transactional
    public void createVoucherOrder(VoucherOrder voucherOrder) {

        Long voucherId = voucherOrder.getVoucherId();
        Long userId = voucherOrder.getUserId();

        long count = query().eq("voucher_id",voucherId)
                .eq("user_id",userId).count();
        if(count>0){
            log.error("一人限购一单");
            return;
        }
        boolean success = seckillVoucherService.update()
                .setSql("stock = stock - 1")
                .eq("voucher_id",voucherId).gt("stock",0).update();
        if(!success){
            log.error("库存不足");
            return;
        }

        save(voucherOrder);

    }

//    @Override
//    @Transactional
//    public Result seckillVoucher(Long voucherId) {
//        Long voucherOrderID = redisWorker.nextID("order");
//        SeckillVoucher voucher = seckillVoucherService.getById(voucherId);
//        LocalDateTime begin = voucher.getBeginTime();
//        LocalDateTime end = voucher.getEndTime();
//        if(begin.isAfter(LocalDateTime.now())){
//            return Result.fail("秒杀还未开始");
//        }else if(LocalDateTime.now().isAfter(end)){
//            return Result.fail("秒杀已结束");
//        }
//        Long result = stringRedisTemplate.execute(SECKILL_SCRPIT, Collections.emptyList(), voucherId.toString(), UserHolder.getUser().getId().toString(),voucherOrderID.toString());
//        int r = result.intValue();
//        if(r != 0){
//            return Result.fail(r==1?"库存不足":"一人仅限购一单");
//        }
//
//
//        proxy = (IVoucherOrderService)AopContext.currentProxy();
//
//        return Result.ok(voucherOrderID);
//    }
    @Override
    @Transactional
    public Result seckillVoucher(Long voucherId) {
        SeckillVoucher voucher = seckillVoucherService.getById(voucherId);
        LocalDateTime begin = voucher.getBeginTime();
        LocalDateTime end = voucher.getEndTime();
        if(begin.isAfter(LocalDateTime.now())){
            return Result.fail("秒杀还未开始");
        }else if(LocalDateTime.now().isAfter(end)){
            return Result.fail("秒杀已结束");
        }
        Long result = stringRedisTemplate.execute(SECKILL_SCRPIT, Collections.emptyList(), voucherId.toString(), UserHolder.getUser().getId().toString());
        int r = result.intValue();
        if(r != 0){
            return Result.fail(r==1?"库存不足":"一人仅限购一单");
        }

        Long voucherOrderID = redisWorker.nextID("order");
        VoucherOrder voucherOrder = new VoucherOrder();
        voucherOrder.setVoucherId(voucherId);
        voucherOrder.setId(voucherOrderID);
        voucherOrder.setUserId(UserHolder.getUser().getId());
        proxy = (IVoucherOrderService)AopContext.currentProxy();
        voucherOrders.add(voucherOrder);

        return Result.ok(voucherOrderID);
    }
//    @Override
//    @Transactional
//    public Result seckillVoucher(Long voucherId) {
//        SeckillVoucher voucher = seckillVoucherService.getById(voucherId);
//        LocalDateTime begin = voucher.getBeginTime();
//        LocalDateTime end = voucher.getEndTime();
//        if(begin.isAfter(LocalDateTime.now())){
//            return Result.fail("秒杀还未开始");
//        }else if(LocalDateTime.now().isAfter(end)){
//            return Result.fail("秒杀已结束");
//        }
//        if(voucher.getStock()<1){
//            return Result.fail("库存不足");
//        }
//        Long userId = UserHolder.getUser().getId();
//        SimpleRedisLock simpleRedisLock = new SimpleRedisLock("voucherOrder",stringRedisTemplate);
//        boolean successLock = simpleRedisLock.tryLock(200000);
//
//        if(!successLock){
//            return Result.fail("一人限购一单");
//        }
//
//        try {
//            IVoucherOrderService proxy = (IVoucherOrderService)AopContext.currentProxy();
//            return proxy.createVoucherOrder(userId, voucherId);
//        } finally {
//            simpleRedisLock.unLock();
//        }
//    }
    @Transactional
    public Result createVoucherOrder(Long userId,Long voucherId){
        long count = query().eq("voucher_id",voucherId)
                .eq("user_id",userId).count();
        if(count>0){
            return Result.fail("一人限购一单");
        }
        boolean success = seckillVoucherService.update()
                .setSql("stock = stock - 1")
                .eq("voucher_id",voucherId).gt("stock",0).update();
        if(!success){
        return Result.fail("库存不足");
    }
        VoucherOrder voucherOrder = new VoucherOrder();
        voucherOrder.setVoucherId(voucherId);
        long voucherOrderID = redisWorker.nextID("voucher");
        voucherOrder.setId(voucherOrderID);
        voucherOrder.setUserId(userId);
        save(voucherOrder);
        return Result.ok(voucherId);
    }
}
