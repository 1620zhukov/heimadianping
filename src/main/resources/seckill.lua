local voucherID = ARGV[1]
local userID = ARGV[2]
local orderID = ARGV[3]

local voucherKey = "seckill:stock:" .. voucherID
local userKey = "seckill:order:" .. voucherID
if(tonumber(redis.call("get",voucherKey))<=0) then
    return 1
end

if(redis.call("sismember",userKey,userID)==1) then
    return 2
end
redis.call("incrby",voucherKey,-1)
redis.call("sadd",userKey,userID)

redis.call("xadd",'stream.orders','*','userId',userID,'voucherId',voucherID,'id',orderID)


return 0