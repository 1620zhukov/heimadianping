package com.hmdp.service.impl;

import cn.hutool.core.bean.BeanUtil;
import cn.hutool.core.util.BooleanUtil;
import com.baomidou.mybatisplus.core.conditions.query.QueryWrapper;
import com.hmdp.dto.Result;
import com.hmdp.dto.UserDTO;
import com.hmdp.entity.Follow;
import com.hmdp.mapper.FollowMapper;
import com.hmdp.service.IFollowService;
import com.baomidou.mybatisplus.extension.service.impl.ServiceImpl;
import com.hmdp.service.IUserService;
import com.hmdp.utils.CacheClient;
import com.hmdp.utils.UserHolder;
import org.springframework.data.redis.core.StringRedisTemplate;
import org.springframework.stereotype.Service;

import javax.annotation.Resource;
import java.util.Collections;
import java.util.List;
import java.util.Set;
import java.util.stream.Collectors;

/**
 * <p>
 *  服务实现类
 * </p>
 *
 * @author 虎哥
 * @since 2021-12-22
 */
@Service
public class FollowServiceImpl extends ServiceImpl<FollowMapper, Follow> implements IFollowService {
    @Resource
    private StringRedisTemplate stringRedisTemplate;
    @Resource
    private IUserService userService;
    @Override
    public Result followById(Long followId, Boolean isFollow) {
        Long id = UserHolder.getUser().getId();
        if(BooleanUtil.isTrue(isFollow)){
            Follow follow = new Follow();
            follow.setFollowUserId(followId);
            follow.setUserId(id);
            boolean success = save(follow);
            if(BooleanUtil.isTrue(success)){
                stringRedisTemplate.opsForSet().add("follow:"+id,followId.toString());
            }
        } else {
            Follow follow = new Follow();
            follow.setFollowUserId(followId);
            follow.setUserId(id);
            boolean success = remove(new QueryWrapper<Follow>().eq("user_id",id).eq("follow_user_id",followId));
            if(BooleanUtil.isTrue(success)){
                stringRedisTemplate.opsForSet().remove("follow:"+id,followId.toString());
            }
        }
        return Result.ok();
    }

    @Override
    public Result getFollowById(Long id) {
        Long userId = UserHolder.getUser().getId();
        Integer count = query().eq("user_id", userId).eq("follow_user_id", id).count();
        if(count==null||count<=0){
            return Result.ok(false);
        }
        return Result.ok(true);
    }

    @Override
    public Result getCommonFollow(Long id) {
        Long userId = UserHolder.getUser().getId();
        Set<String> intersect = stringRedisTemplate.opsForSet().intersect("follow:"+userId.toString(), "follow:"+id.toString());
        if(intersect == null|| intersect.isEmpty()){
            return Result.ok(Collections.emptyList());
        }
        List<Long> collect = intersect.stream().map(Long::valueOf).collect(Collectors.toList());
        List<UserDTO> userDTOs = userService.listByIds(collect).
                stream().map(user -> BeanUtil.copyProperties(user, UserDTO.class))
                .collect(Collectors.toList());
        return Result.ok(userDTOs);
    }
}
