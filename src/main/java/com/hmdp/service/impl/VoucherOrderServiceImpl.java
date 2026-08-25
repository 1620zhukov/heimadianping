package com.hmdp.service.impl;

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
import org.springframework.aop.framework.AopContext;
import org.springframework.data.redis.core.StringRedisTemplate;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import javax.annotation.Resource;
import java.time.LocalDateTime;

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
    @Resource
    private IVoucherService voucherService;
    @Resource
    private ISeckillVoucherService seckillVoucherService;
    @Resource
    private RedisWorker redisWorker;
    @Resource
    private StringRedisTemplate stringRedisTemplate;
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
        if(voucher.getStock()<1){
            return Result.fail("库存不足");
        }
        Long userId = UserHolder.getUser().getId();
        SimpleRedisLock simpleRedisLock = new SimpleRedisLock("voucherOrder",stringRedisTemplate);
        boolean successLock = simpleRedisLock.tryLock(200000);
        if(!successLock){
            return Result.fail("一人限购一单");
        }

        try {
            IVoucherOrderService proxy = (IVoucherOrderService)AopContext.currentProxy();
            return proxy.createVoucherOrder(userId, voucherId);
        } finally {
            simpleRedisLock.unLock();
        }
    }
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
