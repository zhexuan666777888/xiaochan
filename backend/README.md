## 小蚕
使用spring boot + vue3开发

## 本地验证与首次启动

- 后端使用 JDK 17，在 `backend` 执行 `mvn verify`。默认运行离线测试；带 `live` 标签的线上探针不参与常规构建，已有手动禁用的探针仍保持禁用。
- 账号集成测试使用独立 H2 内存数据库，并替换外部查询/消息服务，不读取实际 `data/xiaocan` 数据库。`spring.task.scheduling.enabled=false` 会关闭心跳及动态 cron 调度。
- 前端在 `frontend` 执行 `npm test`、`npm run build`，分别检查回归用例和生产构建/类型。
- 新环境不再自动生成固定密码的管理员。需要自动创建 `admin` 时设置 `INITIAL_ADMIN_PASSWORD`（12–64 位），已有账号与密码不受影响；也可直接通过注册页创建账号。
- 公网部署仍须设置 `AUTH_LOCAL_MODE=false`。登录/注册、令牌验证与图片代理之外的 API 均要求有效账号身份；分享页继续使用链接中的令牌访问。
## tips
- 若服务可被公网访问，可在application.yaml里配置`system:web-url`，配置后wxpusher推送将会采用iframe方式，可直接在wxpusher里面收藏该门店。
- 浏览器收藏网址时直接带上token参数，会自动识别，避免token丢失,例如：http://xxxx.com/?token=xxxxxxxxx
## [前端 github](https://github.com/lyrric/xiaocan-front)
## 更新记录
见 [CHANGELOG.md](CHANGELOG.md)
## 注意
- 歪麦未登录情况下，只能获取两页的数据。
- 小蚕有检测机制，调用频率过高会被腾讯云WAF拦截，会被封禁几个小时（奇怪的是封禁时间内使用登录信息去访问又是可以的）。
- spt来源：[WxPusher消息推送平台](https://wxpusher.zjiecode.com/docs/#/)
## todo
- [x] 通知提醒模式1：指定门店活动提醒
- [x] 通知提醒模式2：自定义通知例如：金额差小于指定数值的
- [x] 通知历史  
- [x] 以及再次通知
## 截图

### 活动列表页

| 首页 | 折线图 |
| :---: | :---: |
| ![首页](images/首页.jpg) | ![折线图](images/折线图.png) |

### 地址管理

| 地址管理 |
| :---: |
| ![地址管理](images/location.png) |

### 通知管理

| 监控列表 | 任务详情 |
| :---: | :---: |
| ![监控列表](images/监控列表页.jpg) | ![任务详情](images/monitor-list-task.png) |

### 推送

| 推送记录 | WxPusher 推送 | wxpusher iframe模式 |
| :---: | :---: | :---: |
| ![推送记录](images/push-store.png) | ![WxPusher推送](images/wxpusher推送.jpg) | ![wxpusher iframe模式](images/spt推送iframe.jpg) |
