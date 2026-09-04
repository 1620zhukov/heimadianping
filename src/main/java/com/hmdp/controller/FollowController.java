package com.hmdp.controller;


import com.hmdp.dto.Result;
import com.hmdp.service.IFollowService;
import org.springframework.web.bind.annotation.*;

import javax.annotation.Resource;

/**
 * <p>
 *  前端控制器
 * </p>
 *
 * @author 虎哥
 * @since 2021-12-22
 */
@RestController
@RequestMapping("/follow")
public class FollowController {
    @Resource
    private IFollowService followService;
    @PutMapping("/{followid}/{isfollow}")
    public Result followById(
            @PathVariable("followid") Long followId,
            @PathVariable("isfollow") Boolean isFollow){
        return  followService.followById(followId,isFollow);
    }
    @GetMapping("/or/not/{id}")
    public Result getFollowById(@PathVariable Long id){
        return  followService.getFollowById(id);
    }
    @GetMapping("/common/{id}")
    public Result getCommonFollow(@PathVariable Long id){
        return  followService.getCommonFollow(id);
    }
}
