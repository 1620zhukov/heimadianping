package com.hmdp.service.impl;

import cn.hutool.core.bean.BeanUtil;
import cn.hutool.core.util.BooleanUtil;
import cn.hutool.core.util.StrUtil;
import com.baomidou.mybatisplus.extension.conditions.query.QueryChainWrapper;
import com.baomidou.mybatisplus.extension.plugins.pagination.Page;
import com.hmdp.dto.Result;
import com.hmdp.dto.ScrollResult;
import com.hmdp.dto.UserDTO;
import com.hmdp.entity.Blog;
import com.hmdp.entity.User;
import com.hmdp.mapper.BlogMapper;
import com.hmdp.service.IBlogService;
import com.baomidou.mybatisplus.extension.service.impl.ServiceImpl;
import com.hmdp.service.IUserService;
import com.hmdp.utils.SystemConstants;
import com.hmdp.utils.UserHolder;
import org.springframework.data.redis.core.StringRedisTemplate;
import org.springframework.data.redis.core.ZSetOperations;
import org.springframework.stereotype.Service;

import javax.annotation.Resource;
import java.time.LocalDateTime;
import java.util.ArrayList;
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
public class BlogServiceImpl extends ServiceImpl<BlogMapper, Blog> implements IBlogService {
    @Resource
    private IUserService userService;

    @Resource
    private StringRedisTemplate stringRedisTemplate;

    @Resource
    private IBlogService blogService;
    @Override
    public Result queryHotBlog(Integer current) {
        // 根据用户查询
        Page<Blog> page = query()
                .orderByDesc("liked")
                .page(new Page<>(current, SystemConstants.MAX_PAGE_SIZE));
        // 获取当前页数据
        List<Blog> records = page.getRecords();
        // 查询用户
        records.forEach(blog -> {
            this.getUserInfo(blog);
            isBlockLiked(blog);
        });
        return Result.ok(records);
    }

    @Override
    public Result queryById(Long id) {
        Blog blog = getById(id);
        getUserInfo(blog);
        isBlockLiked(blog);
        return Result.ok(blog);
    }

    private void isBlockLiked(Blog blog) {
        String key = "blog:like:"+blog.getId();
        if(UserHolder.getUser()==null){
            return;
        }
        Long userId = UserHolder.getUser().getId();
        Double score = stringRedisTemplate.opsForZSet().score(key, userId.toString());
        blog.setIsLike(BooleanUtil.isTrue( score!=null));
    }

    private void getUserInfo(Blog blog) {
        Long userId = blog.getUserId();
        User user = userService.getById(userId);
        blog.setName(user.getNickName());
        blog.setIcon(user.getIcon());
    }

    @Override
    public Result likeBlog(Long id) {

        String key = "blog:like:"+id;
        Long userId = UserHolder.getUser().getId();
        Blog blog = getById(id);
        Double score = stringRedisTemplate.opsForZSet().score(key, userId.toString());
        boolean isLike = score!=null;
        if(BooleanUtil.isFalse(isLike)){
            boolean isSuccess = update().setSql("liked = liked +1").eq("id", id).update();
            if(isSuccess){
                stringRedisTemplate.opsForZSet().add(key,userId.toString(),System.currentTimeMillis());
                blog.setIsLike(true);
            }
        }else {
            boolean isSuccess = update().setSql("liked = liked -1").eq("id", id).update();
            if(isSuccess){
                stringRedisTemplate.opsForZSet().remove(key,userId.toString());
                blog.setIsLike(false);
            }

        }

        return Result.ok(blog);
    }

    @Override
    public Result queryRange5(Long id) {
        Set<String> range = stringRedisTemplate.opsForZSet().range("blog:like:" + id, 0, 4);
        if(range==null||range.isEmpty()){
            return Result.ok(Collections.emptyList());
        }
        List<Long> rangeId = range.stream().map(Long::valueOf).collect(Collectors.toList());
        String ids = StrUtil.join(",", rangeId);
        List<User> list = userService.query().in("id",rangeId).last("order by field(id," + ids + ")").list();
        List<UserDTO> userDTOS = list.stream().map(user -> BeanUtil.copyProperties(user, UserDTO.class)).collect(Collectors.toList());
        return Result.ok(userDTOS);
    }

    @Override
    public Result queryBlogOfFollow(Long max, Integer offset) {
        Long id = UserHolder.getUser().getId();
        Set<ZSetOperations.TypedTuple<String>> typedTuples = stringRedisTemplate.opsForZSet().reverseRangeByScoreWithScores("feed:" + id, 0, max, offset, 2);
        if(typedTuples==null||typedTuples.isEmpty()){
            return Result.ok();
        }
        List<Long> blogs = new ArrayList<>(typedTuples.size());
        long minTime = 0;
        Integer os = 0;
        for (ZSetOperations.TypedTuple<String> typedTuple : typedTuples) {
            blogs.add(Long.valueOf(typedTuple.getValue()));
            long score = typedTuple.getScore().longValue();
            if(minTime == score){
                os+=1;
            }else {
                minTime = score;
                os = 1;
            }
        }
        String str = StrUtil.join(",", blogs);
        List<Blog> blogList = blogService.query().in("id", blogs).last("order by field(id," + str + ")").list();
        for (Blog blog : blogList) {
            getUserInfo(blog);
            isBlockLiked(blog);
        }
        ScrollResult scrollResult = new ScrollResult();
        scrollResult.setList(blogList);
        scrollResult.setOffset(os);
        scrollResult.setMinTime(minTime);
        return Result.ok(scrollResult);
    }
}
