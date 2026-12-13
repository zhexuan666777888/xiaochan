# 更新记录
- 2026年10月2日（定位二批：地址旁快捷按钮 + IP 定位兜底，解决 HTTP 站点定位被拒）
  - **根因**：本站为 HTTP（纯 IP 无域名），Chrome/Edge 对浏览器 Geolocation API 不弹授权
    直接判 PERMISSION_DENIED——上线首试报"定位权限被拒绝"不是用户设置问题，是协议层限制，
    提示去开权限无用。根治要等域名+HTTPS（certbot 路径已在 deploy/README）。
  - **上游再探一宝**（LbsIpLocateProbeTest 收档）：SilkwormLbs 网关有腾讯 IpLocation 封装
    （方法名 IpLocation，body {"ip":"1.2.3.4"}，result 双解析，adcode 是**数字**且跟 IP 走，
    特殊网段 city 为空串退省级）——IP 兜底不依赖第三方服务。
  - 新接口 GET /api/location/ipLocate（免授权，与 location 查询类口径一致）：按客户端 IP
    解析城市级坐标+adcode。取 IP 用 X-Real-IP（nginx 覆盖写，伪造不了）→ XFF 第一段 →
    remoteAddr；内网/回环直接 null。同 IP 成功缓存 1h、失败缓存 5min（上游共享配额）。
    解析抽 parseIpLocationBody + IpLocationParseTest 4 例单测（数字/字符串 adcode 都兼容）。
  - 首页**地址栏旁边**新增圆形定位快捷按钮（定位中图标旋转，reduced-motion 自动停）：
    点击先试浏览器精确定位，被拒/超时自动落 IP 定位并提示"已按网络位置定位到XX"；
    GPS 成功但逆编码+IP 都挂时用原始坐标顶上。IP 定位是城市中心点（离用户可达几公里），
    去重策略从 100 米距离改为按名称精确复用，避免每次点击都堆"IP定位·XX"地址。
  - 地址管理表单的定位按钮维持 GPS-only（表单要精确地址，IP 城市级填表会误导），
    权限被拒文案改为说明 HTTP 限制并引导手动选择。
  - 线上 E2E：宽带 IP 解析出「IP定位·宿迁市/泗阳县」cityCode 321323。

- 2026年10月2日（新功能：定位当前位置按钮 + 上游逆地理编码接入）
  - **上游探明**（LbsGeocoderProbeTest，@Disabled 收档）：SilkwormLbs 网关存在腾讯 Geocoder
    封装——lat/lng 必须是 JSON 数字（字符串 500：GeocoderRequest.lat of type float64），
    result 是二次序列化 JSON 字符串需双解析；ad_info.adcode 由坐标计算、与 x-City 头无关
    （无锡坐标 + 泰州头返回 320206 惠山区）。
  - 新接口 GET /api/location/reverseGeocode?latitude=&longitude=：坐标 -> AddressVO
    （title=POI 名如「南京师范大学(泰州学院)」，address=标准地址含门牌号，
    cityCode=6 位区县级 adcode，与 city-code.json 区县叶子同口径）。
    解析抽纯函数 parseGeocoderBody + GeocoderParseTest 4 例单测；失败返回 data=null 不抛错。
    WAF 退避按 Geocoder 独立隔离，不牵连地址搜索。
  - 首页地址抽屉 footer 新增「定位当前位置」主按钮：GPS -> 逆编码 -> 复用搜索结果同款
    「保存并切换」链路（有真实 id，可直接建监控/收藏）。GPS 米级噪声用 Haversine 100 米内
    去重，命中已存地址直接选中不重复入库；逆编码失败退化为「我的位置+坐标」伪地址，
    权限拒绝/超时给可操作提示。
  - 「地址管理」新增/编辑表单头部加「定位当前位置」按钮：一键填好所在地区 + 详细地址 + 坐标
    （原来要先选地区再搜地址两步）；识别不出行政区时只填坐标让用户补选，不覆盖已填内容。
  - 坐标口径：浏览器 geolocation 为 WGS-84，国内地图系为 GCJ-02，城区偏差几十米——全链路
    （含原启动静默定位）一贯直传不纠偏，新功能保持同口径（useGeolocation.ts 注明）。
  - 本机全量测试 4 处失败均为环境依赖老问题（IframeTest/XiaochanTest 的 SPT 失效、
    WaiMaiTest 的歪麦 token 失效、StackRebate 延迟探针超时），与本次无关。

- 2026年10月2日（动效层评审修复：reduced-motion 合并 + iOS 按压生效 + 颜色渐变找回）
  - prefers-reduced-motion 全站只留 global.scss 一份（150ms 纯淡化口径，按压缩放同步清零），
    theme.scss 旧块删除——原两份同特异性 !important 靠导入顺序定胜负（theme 后导入恰好赢），
    换顺序或删一块降级行为就悄悄变。
  - main.ts 挂 document touchstart passive 空监听：iOS Safari 需页面有 touchstart 监听才激活
    :active，否则"按压缩放 96%"在 iPhone 上不生效。**待真机复验按压与降级效果。**
  - el-button transition 列表补回 color/background-color/border-color 100ms：EP 自带 all .1s
    被覆盖后，悬停变色变成了瞬跳。
  - overflow-x: clip 前补 hidden 回退（Safari < 16 无横向溢出保护，代价仅那批设备 sticky 失效）；
    删 notify-config 关闭钮重复白色规则（已被全局关闭钮块覆盖）；history-dialog 移动端宽度
    边距 32px 统一为 24px（保留 100% 基准，桌面端不算滚动条宽度）。

- 2026年10月1日（全站动效层 + 弹窗关闭按钮高可见化）
  - 关闭按钮：蓝头弹窗（账号/通知配置）改白叉+半透明圆底（hover 提亮、按下缩放），白头弹窗
    （监控/历史）改深灰叉+淡圆底，钮区统一 40px——原 16px 灰叉在蓝底上几乎看不见。
  - 全局动效层（global.scss，Apple Fluid Interfaces 口径）：可点元素按下即缩放 96%（100ms，
    pointer-down 生效不等 click）；路由页切换过渡（退场 120ms / 进场 220ms，配合 App.vue
    <transition name="page" mode="out-in">，keep-alive 兼容）；首页门店卡片入场错峰上浮（前 8 张
    各差 30ms）+ 桌面 hover 浮起；加载骨架屏加流光。全部只动 transform/opacity，不掉帧。
  - prefers-reduced-motion 用户全站降级为纯淡入淡出（前庭安全）。

- 2026年10月1日（安全加固批次：改密功能 + 默认密码轮换 + nginx 加固）
  - 新接口 POST /api/user/change-password（ChangePasswordDTO @Valid：原密码+新密码 6-64 位）；
    UserServiceImpl.changePassword 校验原密码 BCrypt 通过后更新，token 不轮换、已登录设备不掉线。
    老 SPT 注册账号（passwordHash 为空）明确报"原密码不正确"。
  - 前端「账号信息」页签新增修改密码表单（原密码/新密码/确认 + 两次一致性校验）。
  - **管理员默认密码已轮换**（admin 原为部署脚本生成的 admin123456，公网高危；已用新接口
    在线改密并验证旧密码被拒/新密码可登录），新凭据存 deploy/管理员密码.txt。
  - nginx：加 X-Content-Type-Options/X-Frame-Options/Referrer-Policy 三个安全响应头；
    /guide/ 海报图 30 天长缓存（文件名内容 hash）。
  - 数据库备份保留 7 → 30 份（≈ 一个月滚动，磁盘无压力）。
  - 前端路由表去掉重复的 /tutorial 注册（vue-router duplicate 警告源）。
  - 移动端体检：首页/地址/监控/通知记录四页均无横向溢出（390px 视口实测）。
  - HomeView（3900+ 行）拆分继续保持为路线图项：无前端测试覆盖，本轮判断不动它。

- 2026年10月1日（教程页线上 403 修复 + UI 打磨；用户弹窗移动端修复）
  - **/tutorial 线上 403**：海报图放在 public/tutorial/ → dist/tutorial/ 目录与路由同名，
    nginx try_files $uri/ 命中目录（无 index、autoindex off）直接 403，教程页上线以来从未打开过。
    修复：海报迁到 public/guide/ + nginx 改 try_files $uri /index.html（纯 SPA 不需要 $uri/），
    配置已同步服务器并 reload。
  - 部署脚本 tools/deploy_frontend.py 改为递归上传 dist 子目录（原只传根文件+assets/，
    guide/ 海报首次部署漏传——curl 200 是 SPA 回退的 HTML，content-type 才能识别真假）；
    清掉服务器残留的 frontend/tutorial/ 旧目录。
  - 教程页 UI 打磨：「使用指南」hero 徽标、卡片标题蓝色强调条、海报改磁贴式卡片（居中+柔和投影）、
    表格斑马纹、卡片入场动画与 hover 浮起；内容未动（两份 md 仍为定稿口径）。
  - 「账号与渠道设置」弹窗移动端修复：EP 新版根元素 16px + 主题 __body 25px 双层内边距把
    390px 屏的内容挤到 257px（文字竖排、关闭钮出屏）。移动端清零两层横向 padding、
    宽度统一 calc(100vw - 24px)，自检行允许换行；监控/通知配置弹窗同类隐患一并处理。

- 2026年10月1日（上线首日修复：上游WAF降频 + 放单预测页路由补全）
  - 上游降频四项（应对腾讯云 WAF 对机房 IP 的 403 风控，上午 10:10 起列表接口被拦）：
    - 列表缓存 TTL 60s → 5 分钟（用户浏览与全部监控任务共享，上游列表请求压到真人节奏）；
    - WAF 退避上限 10 分钟 → 30 分钟（每次 403 都在给 IP 信誉记一笔，少撞墙早解封）；
    - 叠加/比例返/歪麦实时池缓存 TTL 60s → 2 分钟；
    - 本地快照池兜底窗口「仅今日」→ 近 3 天（LIMIT 6000，按 uniqueId_skuId 去重保留最新一条，
      旧天数只补位今天未出现的门店）。FavoriteGuardTask/护航仍用独立「今日」窗口，不受影响。
  - 放单预测页面 404 修复：前端路由表一直没注册 /store-inventory（视图 StoreInventoryHistoryView
    与后端 /api/schedule/profile、/api/store-inventory-history 均早已就绪），叠加页「⚡放单预测」
    点击后空白。补路由即可。
  - 前端 401 体验重构：拦截器 1.5s 去抖，数据页 401 静默软跳 /login?reason=auth（顶部温和提示条 +
    登录后按 ?redirect 回跳），分享页单条提示；NavBar 无 token 不发用户态请求（挂载窗口期抢跑问题）；
    修复 LoginView token 登录 api.get 参数包两层导致 token 登录必失败的 bug。
  - 新增本机一键部署脚本 tools/deploy_frontend.py（paramiko 传 dist 并清理旧 hash 资源）。

- 2026年9月30日（强制登录体系：账号密码注册/登录）
  - 账号体系升级：注册从"SPT+验证码"解耦为**用户名+密码**（BCrypt 哈希，hutool 自带实现零新依赖），
    注册即登录返回专属 token。SPT 微信推送、歪麦/晓晓令牌全部变为登录后在「账号」弹窗里的绑定项，
    注册门槛降到最低（用户名 2-20 位唯一 + 密码 ≥6 位）。老 SPT 账号无感兼容（username/password_hash
    可空列 + Token 登录入口保留，同 SPT 重复注册仍返回原账号）。
  - 新接口：POST /api/user/register-account、POST /api/user/login（同 IP 注册每分钟 2 次、
    登录每分钟 5 次防爆破，取 X-Forwarded-For 真实 IP）。user 表加 username/password_hash 列 +
    username 唯一约束。
  - 前端强制登录：新增全屏 LoginView（登录/注册分段 + 老 Token 登录兜底 + 教程链接），
    路由守卫未登录（无 token）只能访问 /login、/tutorial、/s/ 分享页；axios 收到 401 清 token
    跳 /login；NavBar 启动逻辑不再兜底写入 default_local_token（旧逻辑会破坏未登录判定），
    「退出登录」= 清 token 回登录页；App.vue 不再预写默认 token。
  - 教程页新增"第 0 步：注册账号"。

- 2026年9月30日（收藏护航：收藏即自动监控）
  - 新增 FavoriteGuardTask（每分钟第 45 秒错峰）：收藏门店自动获得三类微信提醒，数据源全部消费
    本地库存快照（监控任务每分钟落库），不为收藏店额外请求上游：
    🟢 放单实时提醒（可抢单数从无到有的边沿检测，重启首轮只建基线防轰炸）；
    💰 低价机会（净实付 = 满X−返Y ≤ 5 元，状态检测）；🔥 0元免单（净付 ≤ 0，优先级最高）。
    防骚扰：每用户每店每天最多 3 条、同类型当日去重、只推已绑定 WxPusher 用户。第一版覆盖
    小蚕满减收藏（歪麦/晓晓无连续快照观测）。判定口径抽纯函数 + 4 例单测（FavoriteGuardTest）。
  - RestockPredictTask 放单预告扩展：推送对象从"建了指定门店监控的属主"扩展到"收藏了该店的用户"
    （收藏 = 盯店意愿），目标按 userId 去重合并，去重键从 configId|slot 改 userId|uniqId|slot。
  - 快照 sku_name「满X返Y」解析抽公共 util/XiaoChanSnapshotParser（本地快照池与护航共用口径）。
  - 前端收藏页签顶部加"收藏护航已开启"说明条。

- 2026年9月30日（第七轮·上线准备：WAF 可用性专项 + 安全加固 + 部署链路）
  - 小蚕满减"看得见"专项（根因修复）：
    - WAF 退避按接口隔离：旧实现全局一个退避开关，列表接口（GetStorePromotionList，长期被 403）
      一被拦就把搜索/详情/地址全部秒杀——"小蚕满减页签空白"的直接根因。现在每个 methodName
      独立退避状态，列表被拦不再连累搜索/详情。
    - 上游请求全局节流：并发≤2 + 相邻请求间隔≥100ms（回退链 10 路并发搜索正是触发
      腾讯云 WAF 频率封禁的主因）。
    - 本地快照池兜底：store_inventory_history 的 sku_name 对满减活动固定是「满X返Y」，可解析
      重建 price/rebatePrice。实时搜索与今日推送历史都缺位时，从今日快照重建满减池，上游被
      全面拦截时页面不再空白。
    - 退避期内用户请求不再报错：列表接口被拦时跳过上游直走回退链；搜索失败静默转回退；
      详情补充在详情接口被拦时跳过。
    - 列表结果 60s 缓存 + 过期先回旧数据（后台单飞刷新）：翻页/刷新不再每次全量重拉
      （旧实现每翻一页都重拉最多 300 条×10 页串行）。叠加基准池同样补了"拉取为空回退旧池"。
    - 可观测：/api/xiaochan/query 响应头 X-XC-Source 标记数据来源（live/cache/stale/fallback/
      snapshot），前端页签顶部展示"上游受限，展示本地快照"提示条；pool-status 健康条新增
      xcWafBlockedSec（上游受限剩余秒数）。
  - 上线安全加固：
    - 新增 system.auth-local-mode（默认 true 保持本机体验；公网必须 AUTH_LOCAL_MODE=false）：
      false 时空 token/default_local_token 一律 401（新 AuthException → 全局异常处理器映射 401），
      杜绝"匿名=机主"裸奔；注册流程兼容匿名（直接走独立新用户分支）。
    - token 加固：新 token 16→32 位十六进制（完整 UUID）；user.token 加唯一约束；
      新增 POST /api/user/reset-token 重置接口（旧 token 立即失效，泄露补救），前端账号弹窗加按钮。
    - 前端 axios 拦截器：401 → 清本地 token + 广播 xc:unauthorized，NavBar 自动弹出登录引导。
    - 注册频控：sendSptCode 同一 IP 每分钟 1 条、每小时 5 条（取 X-Forwarded-For 真实 IP）。
    - 晓晓 token 跨用户回退加开关 system.xiaoxiao-fallback-owner-token（默认 true 亲友模式可借用
      机主 token；设 false 关闭）。
  - 部署链路（deploy/）：
    - docker-compose（backend + Caddy 自动 HTTPS）+ Caddyfile（前端静态 + SPA 回退 + /api 反代）
      + .env.example + 《部署手册》（deploy/README.md，复制粘贴级）。
    - 生产 Dockerfile 精简为 JRE 镜像、补日志卷挂载、JAVA_OPTS 可调、TZ=Asia/Shanghai。
    - logback 三个 appender 显式 UTF-8（此前 Windows 落 GBK，Linux 乱码）；.gitignore 补 data/
      （H2 库文件含全部用户 token，绝不入库）。
  - 算法提速：
    - 晓晓池"一次翻页两用"：旧流程同一轮叠加分析按满减/比例返两种语义各翻最多 10 页
      （日志实测 152+149 两份并行），合并为一次全量翻页内存分流（XiaoxiaoCombinedResult），
      每轮省约 10 次上游请求。
    - 比价兜底 7 关键词串行改并行（每个是一次上游 HTTP）；小蚕列表/搜索兜底缓存加上限（100 条，
      淘汰最旧）。
  - 移动端适配（浏览器 375/768/1280 三档实测）：
    - viewport-fit=cover + lang=zh-CN + iOS 底部横条 safe-area（body 与弹窗）+ overflow-x clip
      防横向溢出；base.css 移除与浅色主题打架的 dark 模式残留。
    - 叠加卡片窄屏修复：店名不再被长 badge 挤成一字一行（store-info-left flex:1 + 店名可换行，
      badge 允许折行 max-width 62%）；底部"放单预测/关注"窄屏换行不挤压。
    - 账号弹窗 ≤768px 四页签改原生触摸横滑（隐藏箭头翻页）；库存图表窄屏字号/图例/旋转压缩，
      转屏跨断点自动重渲染。
- 2026年9月29日（第六轮·全量加固）
  - 后端稳定性：
    - 修复 XiaochanHttp 响应泄漏（postWithRes 非 200 不 close、searchAddress 从不 close → try-with-resources；
      WmmtHttp/XiaoxiaoHttp 本就正确）。WAF 403 指数退避上线：被拦截后 30s 起、翻倍、封顶 10 分钟，
      退避窗口内快速失败不再高频撞墙，任一次成功即复位。
    - 全部线程池补 @PreDestroy（消息 flush 调度器 / 数据拉取池 / 收藏并发池）；库存写库改有界队列(500)+
      CallerRunsPolicy 背压，实体映射挪到提交线程做快照，消除与 fillFavoriteIds 的共享可变 StoreInfo 竞态；
      flushBatch 兜底异常（此前 ScheduledExecutorService 静默吞掉）。
    - 监控任务逐配置隔离异常（StoreTask/MinimumPay/StackRebate 照抄 RestockPredictTask 模式），
      单条脏 extConfig 不再中断整轮；StackRebateTask 过滤补 price/rebatePrice 判空。
    - 收藏刷新（原串行 N+1，最坏 100s）改 8 线程并发池 + 15s 超时；补地址归属校验（locationId 不属当前用户即拒绝）。
    - 池缓存达 200 上限时改为淘汰最旧条目（原整体 clear() 命中率断崖）；删除叠加管线里只写不读的
      favoriteMap 死代码（省一次收藏表全查）。
  - 后端安全：
    - 图片代理补 SSRF 防护（解析目标主机，拒绝回环/内网/链路本地/组播）+ 5MB 大小上限。
    - 验证码：5 分钟 TTL（此前永不过期且 hasPendingCode 恒真）、SecureRandom 替换可预测种子、
      连续失败 5 次作废（穷举防护）、日志打码。
    - CORS 从 allowedOriginPatterns("*")+credentials 收紧为白名单（默认仅本机端口，
      `system.allowed-origins` 配置可扩）；getUserInfo token 优先走请求头不再落 URL；
      spt/token 相关日志全部脱敏。
  - 后端接口口径：
    - 全局异常处理器返回真实 HTTP 状态码（400 业务/参数、404 路径、500 服务器，此前全 200），
      响应体仍为 BaseResult；前端拦截器同步改为优先读 body.msg。
    - H2 数据库每日 03:30 自动备份（BACKUP TO，保留 7 份，data/backups/）；schema.sql 的 user 建表
      补齐 xiaoxiao_token 列（此前靠 ALTER 隐式迁移）；ddl.sql 顶部加「勿执行」警告（全量 DROP 的 MySQL dump）；
      Dockerfile 修正 EXPOSE 8080→10234 并声明 VOLUME /app/data。
  - 前端：
    - element-plus 按需引入（main.ts 显式注册实际用到的 29 个组件 + 各自样式；本机 npm 装不上
      unplugin，故不用自动按需方案）：JS 965KB→458KB、CSS 362KB→187KB；echarts manualChunks 单独分包后
      库存图表页 chunk 505KB→5KB，首屏只拉 index(28KB)+router(25KB)+element-plus(458KB)。
      新增模板组件后需同步补 main.ts 注册与样式清单。
    - 错误弹窗统一：拦截器一次弹（HTTP 错误优先读 BaseResult.msg），删除 5 个视图里 20+ 处 catch 重复兜底弹窗。
    - 分享页（/s/）不再挂载 NavBar（旧实现仅 CSS 隐藏，三个状态请求 + 两个 5 分钟轮询照跑）；
      NavBar 轮询加 document.hidden 跳过（后台标签不再耗电耗流量）。
    - 收藏/启停/屏蔽/解除屏蔽按钮加在途防抖（快速双击会重复提交）。
    - 修复文案分叉与错误提示：三视图各抄一份的 getPlatformName/getPlatformClass/getStoreTypeName/
      copyStoreName 收敛到 src/constants/platform.ts 与 src/composables/useClipboard.ts
      （XC_MTSJ 统一译「小蚕赏金」、WM_MTSJ 统一译「歪麦赏金」）；「歪卖满减」错别字改「歪麦满减」；
      NavBar 复制推广链接错弹「门店名称已复制」改正。
  - 验证：mvn compile 通过，StackRebateCalculatorTest 15 例 + StoreNameMatcherTest 13 例全绿；
    前端 vue-tsc + vite build 通过（产物明细见上）。
  - 遗留（低收益高风险，未动）：HomeView.vue（4398 行，其中 725 行非 scoped 全局样式）拆分；
    四份「翻页+熔断」适配器与四处 token 三级回退逻辑收敛（参数口径不一致，合并需先统一行为再动）。
- 2026年9月29日（第五轮）
  - 🔥 忽略名单全链路上线（此前 /api/xiaochan/ignore 只有"功能未开放"的 stub）：
    新增 `ignored_store` 表（用户+uniqId 唯一索引，schema.sql 幂等建表）、
    `IgnoreStoreService`（含 VO 级通用过滤：叠加/比价条目任一侧命中屏蔽即整条剔除）、
    `/api/ignore/list|add|remove` 管理接口，`/api/xiaochan/ignore` 转真实现。
    过滤覆盖：小蚕满减/赏金、歪麦、晓晓、聚合搜索、叠加页（控制器层按当前用户过滤；
    晓晓在过滤前先落库存快照，屏蔽不影响库存曲线完整性）+ `BaseTask` 统一过滤（全部监控类型推送静默）。
    前端：首页门店卡片新增 🚫 屏蔽按钮（确认后本地同步移除），监控管理页新增「屏蔽门店管理」卡片（解除屏蔽）。
  - 叠加算钱核心抽纯函数：`util/StackRebateCalculator`（比例口径/限额封顶/净成本/0元免单判定与文案/
    跨日时段/择优/比价合并，全部无 IO 无 Spring），`StoreCompareServiceImpl` 改为委托，行为零变化；
    新增 `StackRebateCalculatorTest` 15 例锁死口径。注意：pom 默认 skipTests=true，跑测试需
    `-Dmaven.test.skip=false -DskipTests=false`（Iframe/Xiaochan/WaiMai/延迟探针 4 个测试依赖真实外网与
    有效 SPT/token，离线必挂，非回归）。
  - 渠道健康条：新增 `GET /api/compare/pool-status`（三个实时池的条数、比例返各平台贡献、缓存写入时间；
    缓存未热返回 null，前端隐藏而非显示 0），叠加页在筛选行上方展示"数据源：小蚕满减X · 歪麦X · 晓晓X · 池子 Ns 前"。
  - 小项清理：小蚕 version/UA 挪配置（`system.xiaochan.version/user-agent`，`XiaochanHttpSettings` 启动注入，
    上游校验版本时改配置即可）；删除空类 RedisConstant；删除前端 api 拦截器里的 401 死分支（本地免登录模式
    后端不会返回 401）。`WmmtHttp.main` 交互式解密探针保留（抓包排查仍有用）。
- 2026年9月29日（第四轮）
  - 新增放单预测推送：`tasks/RestockPredictTask`（每分钟第 30 秒错峰执行）。此前 `StoreScheduleAnalysisService`
    已能从库存快照算出预测放单时段（predictedTimes）但无任务消费、只在前端被动展示；现在当某门店的预测时段
    进入「提前 N 分钟」窗口时，向该门店的「指定门店监控」（STORE_ACTIVITY）属主直接推送微信预告（含难度与近 7 天
    放单次数），写入批次记录可在通知记录溯源。限定小蚕满减门店（预测数据源只有小蚕库存快照）、
    近 7 天放单 ≥3 次才推；画像按 uniqId 缓存 30 分钟，当日（门店×时段）内存去重，重启丢失的最坏结果是重复一条预告。
  - 监控与查询共享池子补齐最后一环：`StoreCompareServiceImpl` 的「小蚕满减基准池」（150 条全量拉取 + 7 个
    兜底关键词搜索，叠加管线里请求量最大的一段）此前是唯一不带缓存的拉取源——叠加监控每分钟冷启动全量拉，
    用户开叠加页再拉一遍。新增 `xcManjianPoolCache`（与歪麦满减池/比例返池同 TTL 60s、同"空池不缓存"策略）：
    监控刷新使缓存常热，用户查询毫秒开，上游请求量减半（降 WAF 风险）。
  - 前端库存图表页 chunk 从 1.1MB 降至 517KB：echarts 由全量引入改为按需引入
    （echarts/core + LineChart + Grid/Legend/Tooltip + CanvasRenderer），功能不变。
  - 前端整体 UI 切换为 Apple 风格（iOS 系统蓝 #007AFF tint、悬浮胶囊导航栏 sticky + 半透明材质、
    pill 按钮 + :active 按压反馈、标题负字距、prefers-reduced-motion/-transparency/-contrast 三档无障碍降级），
    新增 `frontend/src/styles/theme.scss` 全局换肤（main.ts 最后引入）；详见页面呈现，此处仅记档。
- 2026年9月29日（第三轮）
  - 🔥 修复晓晓满减活动被整店过滤：9/28 误将 `is_silk=true` 判定为"未登录占位假门店"而整店丢弃，
    实测（解密上游原始响应）晓晓的满减活动（cashback_type=0，"满20返10"这类，带真实 task_id/名额/状态/时段）
    全部挂在 is_silk=true 门店上。改为仅过滤"无 task_details 的 is_silk 门店"（占位大牌由空任务过滤兜住），
    is_false_data 照旧过滤。修复后同坐标返回 25 条（19 比例返 + 6 满减），此前满减恒为 0。
- 2026年9月29日（第二轮）
  - 晓晓满减全链路接入：新增 `StoreTypeEnum.XX_MANJIAN("晓晓满减")`，解析层按上游 cashback_type 分流
    （=1 比例返 XX_MTSJ，=0 满减 XX_MANJIAN）。适配器新增通用拉取 `fetchStoreInfos(storeType, location, keyword)`
    / `fetchManjianStores(lon, lat)` / `searchAllActivities(...)`，翻页与搜索支持全类型（ratioOnly 开关）。
  - 满减监控与 0 元免单支持晓晓：StoreTask / MinimumPayService 按 storeType=XX_MANJIAN 分流走晓晓接口
    （参照歪麦模式），监控创建校验与前端下拉放开「晓晓满减」。
  - 叠加管线基准侧并入晓晓满减池（与歪麦满减同位），跨平台「满返/满减 × 比例返」配对自动包含晓晓；
    叠加卡片原有的多平台横向比价（allRatioCandidates）对晓晓比例返自动生效。
  - 聚合搜索（/api/store/search，找其他平台同款门店）加入晓晓结果。
  - 收藏刷新支持晓晓满减类型，并补上该路径缺失的 adCode（用 XiaoxiaoHttp.DEFAULT_AD_CODE=320206，
    实测该参数全国通用不绑城市）；库存快照 SKU 名修复晓晓两类活动显示「未知」的问题。
  - XiaoxiaoAdapterTest 断言更新为两类活动分别校验（比例返校验 ratio，满减校验 price/rebatePrice），3 用例通过。
  - adCode 实测结论：列表接口只要求该参数非空，任意合法 adCode 返回相同结果（门店跟随经纬度），换城市无需改配置。
- 2026年9月29日
  - 🔥 修复晓晓比例返拉取恒为 0 条：晓晓列表接口实测不带 adCode 时返回空列表（带 320206 返回 18 家门店）。
    适配器翻页/搜索此前均不传 adCode；首页「晓晓」页签走的 /api/xiaoxiao/taskList 前端表单也不带。
    新增配置 `system.xiaoxiao.ad-code`（默认 320206，无锡新吴区；该值由小程序端生成、上游无反查接口，
    换城市需同步更新），适配器与控制器在调用方未传时统一落此默认值。
  - 修复本机模式（default_local_token）下歪麦/晓晓 token 状态显示恒为「未配置」：库中无 default_local_token 行
    （id=1 曾被注册流程升级为随机 token）时，getByToken 兜底改为回源数据库 id=1 机主行，不再返回内存静态
    DEFAULT_USER（其 waimai_token/xiaoxiao_token 恒为 NULL）。同 id 同数据，写路径本就落在 id=1，语义不变。
  - 补记 9 月 28 日批次：晓晓优选接入（列表接口 AES-256-CBC 解密逆向、XiaoxiaoHttp/XiaoxiaoRatioAdapter/
    StoreTypeEnum.XX_MTSJ、前端三视图适配、晓晓令牌页签与 /api/user/xiaoxiao-token），当日 CHANGELOG 漏记。
- 2026年9月28日
  - 新增歪麦 token 失效自动提醒：已配置 token 的情况下，歪麦调用返回 4000010「请登录」时
    记录失效标记（WmmtServiceImpl 内存态，成功即清除；搜索路径的「请登录」不再被逐页容错吞掉），
    `GET /api/user/waimai-token` 返回 authError/authErrorMsg；前端顶部提示条显示「歪麦 token 已失效」
    并提供一键打开更新页签，每 5 分钟刷新状态。匿名请求的「请登录」不视为失效。
- 2026年9月26日（第三轮）
  - 新增歪麦 token 绑定功能：`GET/POST /api/user/waimai-token`（查询状态/保存并立刻验证，验证失败不影响保存）。
    此前 user.waimai_token 恒为 NULL 且全站无设置入口，歪麦只能匿名请求上游，被间歇性以 4000010「请登录」拒绝，
    导致歪麦搜索/比例返/满减监控整条渠道掉线。前端在「账号与微信推送」弹窗新增「歪麦令牌」页签：
    当前状态、抓包指引（电脑微信开小程序 → 抓包工具复制 waimaimingtang.com 请求头 token → 粘贴保存）、保存即验证。
- 2026年9月26日（第二轮）
  - 🔥 修复跨分店错配（线上实例：塔斯汀堰桥街店的满返 × 塔斯汀万达店的比例返被配成"0元免单"，两笔返利分属两家门店根本不能叠加）：
    StoreNameMatcher 分店比对新增行政区划前缀剥离（"无锡市惠山区堰桥街店"→"堰桥"），杜绝"无锡/惠山"
    这类同区所有分店共享的前缀把核心词 Jaccard 抬到 0.4 的假重合。新增回归测试（StoreNameMatcherTest 共 13 例）。
  - 🔥 修复歪麦搜索失效：上游 getShopList 的 shopName 过滤语义不可靠（实测"美滋滋/熊/烤肉"能命中，
    "饺子/米线/塔斯汀"明明有名字含该词的门店却返回 0）。改为拉 3 页浏览池后本地 contains 过滤
    （WmmtServiceImpl.searchByPool，逐页容错、约 6s），搜索结果一次性返回；浏览模式不受影响。
    探针 WaimaiSearchProbeTest 直连上游验证三个此前失效的关键词全部命中。
- 2026年9月26日
  - 🔥 修复叠加套利"不同店铺被配到一起"的假阳性：StoreNameMatcher 三条路径收紧——
    ① cleanName 噪声词（汉堡/咖啡/炸鸡等）只剥末尾且至少保留 2 字符（旧实现把"汉堡王"侵蚀成"王"，与"王记XX"误配）；
    ② 删除"最长公共前缀 ≥0.6"判据（短品牌 2~3 字前缀巧合太多：塔斯汀/塔斯丁堡）；
    ③ 包含判定要求被包含方 ≥2 字符、Jaccard 重排判定要求名字 ≥5 字符。
    原则不变：宁可漏配，不可错配。StoreNameMatcherTest 新增 3 例回归（共 12 例）。
  - 修复首页"小蚕赏金"页签浏览模式翻页判据：改为与后端一致的「本页是否带来新活动」，
    不再用"游标回显=终止"（上游 pv_id 常原样回显，旧判据把覆盖截断在头一两页）。
  - 修复首页 onMounted 双源竞态：已有保存地址时设备定位不再覆盖坐标、不再重复触发搜索。
  - WxPusher 推送（MessageHttp）补上 10s 超时：此前无超时，上游挂起会占死 flush 线程导致后续通知静默滞留。
  - 叠加套利的抢单时段判断 isCurrentTimeInRange 支持跨日时段（22:00-02:00），与满减列表口径对齐。
  - 推送消息模板空值防护：单条脏数据（如 start_time 为 NULL）不再 NPE 拖垮整批通知。
  - 启停监控接口补属主校验（toggleStatusForCurrentUser）：此前任何用户可启停他人配置。
  - getByToken 语义收紧：未知 token 改为明确报错，不再静默降级成机主（id=1）身份；
    空值/default_local_token 仍走本机免登录模式，本地使用不受影响。
  - 执行间隔判断（isIntervalDue）只统计成功的执行记录：失败后不必等满间隔即可重试（与注释本意对齐）。
  - schema.sql 补 8 个二级索引（库存历史的 unique_id/create_time、推送历史的 配置+门店/地址+时间/批次ID、
    任务执行历史的 配置+时间、消息批次的 用户/时间），消除高频查询的全表扫描。
  - 新增 DataRetentionTask 每日清理：库存快照保留 30 天、任务执行历史保留 90 天（用户可见的通知历史一律不删）。
  - 移除前端已无入口的"报名/忽略"死代码（handleApply/handleIgnore，后端接口保留明确报错）。
- 2026年8月11日
  - 修改各种BUG。
  - 新增位置的地区选择，从级联选择改为下拉选择，方便手机端操作。
- 2026年8月6日
  - 美化了spt推送的内容样式
- 2026年7月29日
  - 门店推送历史（store_pushed_history）字段对齐 StoreInfo：storeId 改为 uniqId（字符串），兼容美团赏金无 storeId 的场景；promotionId 改为字符串
  - 移除 ifNew、openHours 字段，新增 storeTypeEnum、distanceStr、rebateRatio、rebateMax 字段，推送历史支持记录赏金类活动信息
  - 去重查询改为按 notifyConfigId + uniqId 匹配（findByNotifyIdAndUniqIdToday/All）
  - 存量库需执行 ddl.sql 末尾 2026年7月29日的 ALTER 语句迁移表结构
- 2026年7月27日
  - 收藏门店接口支持门店名称模糊过滤与分页
- 2026年7月24日
  - 增加了收藏功能
  - 增加了库存折线图
- 2026年7月15日
 - 同门店活动折叠显示
 - 可快速搜索美团赏金的活动信息
 - 增加了小蚕-美团赏金的活动信息
- 2026年7月10日 支持corn表达式（未测试）
- 2026年7月7日 
  - 运行了一段时间，未发现恶性BUG
  - 增加了门店关键字监控配置
- 2026-04-20 基本完成，待测试.
- 2026-04-17 重构中，全采用全后端分离，支持H5，改动较大
- 2025年 小蚕有ip检测机制，用了接口请求后，过一段时间后，ip会被封禁，app也会无法使用，用代理可能避免这个问题。
- 2025年8月30日 ip检测机制应该是判断有没有调用其它接口，优化后目前运行了两天暂时未被block。
- 2025年9月21日 取消了轮训和通知，加入了新的页面，可以手动查询活动列表。后期可能会做更加复杂的轮训推送。
- 2025年9月22日 优化了列表，搜索使用官方的搜索接口。不排序则使用官方的分页接口。其它情况获取一批次的数据，手动排序过滤
- 2025年9月23日 添加了活动可抢通知功能，每十分钟检测一次，新增了通知管理页面。
- 2025年9月24日 
    - 添加了自定义通知功能，支持金额差小于指定数值的活动通知，每30分钟检测一次。
    - 优化了不同规则的通知逻辑。
- 2025年11.21 移除不必要的接口调用，修改获取门店列表接口
- 2025年11.25 X-Nami采用算法生成不再固定。
