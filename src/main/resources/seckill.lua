local stock, owners = KEYS[1], KEYS[2]
local user, order = ARGV[1], ARGV[2]
local starts, ends = tonumber(ARGV[3]), tonumber(ARGV[4])
if not user or not order or not starts or not ends then return -1 end
local t = redis.call('TYPE', owners).ok
if t ~= 'none' and t ~= 'hash' then return -1 end
local owner = redis.call('HGET', owners, user)
if owner == order then return 0 end
if owner then return 2 end
local now = tonumber(redis.call('TIME')[1])
if now < starts or now >= ends then return 3 end
if redis.call('TYPE', stock).ok ~= 'string' then return -1 end
local n = redis.call('GET', stock)
if not (n == '0' or n:match('^[1-9]%d*$')) or #n > 10 or tonumber(n) > 2147483647 then return -1 end
if n == '0' then return 1 end
redis.call('DECR', stock)
redis.call('HSET', owners, user, order)
return 0
