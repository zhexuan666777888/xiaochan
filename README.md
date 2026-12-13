# 小蚕惠生活 · 多平台活动聚合与监控推送系统

基于 Spring Boot 3 + Vue 3 构建的外卖/团购返现活动聚合查询、同店满减×比例返现叠加计算、放单库存监控与微信提醒系统。

> 本项目基于开源项目 [lyrric/xiaochan](https://github.com/lyrric/xiaochan) 与 [lyrric/xiaocan-front](https://github.com/lyrric/xiaocan-front) 进行二次开发与整合。

## 核心功能

- **多平台活动聚合**：支持小蚕满减（小豆）、小蚕赏金（美团返返）、晓晓优选、歪麦霸王餐活动检索与筛选。
- **同店叠加套利计算**：自动匹配同一门店的「满减活动」与「比例返现活动」，计算净实付成本并识别「0 元免单 / 倒赚」机会。
- **定时监控与收藏护航**：支持指定门店、最小实付、关键字、叠加免单监控，以及收藏门店放单/低价自动提醒。
- **微信实时推送**：接入 [WxPusher 极简推送（SPT）](https://wxpusher.zjiecode.com/docs/#/)，支持聚合卡片与内嵌网页交互（公网部署模式）。
- **多账号与安全隔离**：支持用户名/密码注册登录，各用户独立绑定 WxPusher SPT 与歪麦/晓晓抓包令牌；开箱内置 H2 本地数据库，无需额外配置 MySQL。
- **库存历史与放单预测**：记录门店库存变动折线与历史补货时段分析。

## 目录结构

```text
├── backend/                # Spring Boot 3 后端（JDK 17 + Maven + MyBatis-Plus + H2）
├── frontend/               # Vue 3 + Vite + TypeScript + Element Plus 前端
├── deploy/                 # 生产部署配置（systemd + Nginx / Docker Compose + Caddy）
├── yaoqingma/              # 教程配套平台入口海报
├── start-all.ps1           # Windows 一键启动脚本（后端 10234 + 前端 5173）
├── 一键启动系统.bat         # Windows 双击启动入口
├── 一键停止系统.bat         # Windows 双击停止入口
├── 抓包获取token教程.md     # 歪麦 / 晓晓小程序令牌抓包教程
└── 邀请码使用教程.md         # 新人上手与多平台配对教程
```

## 快速开始（本地开发 / 单机运行）

### 环境要求

- **JDK 17+**
- **Maven 3.9+**
- **Node.js 20.19+ 或 22.12+**

### 方式一：Windows 一键启动

1. 安装前端依赖（首次运行前执行一次）：
   ```powershell
   cd frontend
   npm install
   ```
2. 回到根目录，双击 `一键启动系统.bat`（或在 PowerShell 执行 `./start-all.ps1`）。
3. 启动完成后自动打开 `http://localhost:5173`（后端监听 `10234` 端口，数据库文件自动落盘在 `backend/data/xiaocan.mv.db`）。
4. 停止服务可双击 `一键停止系统.bat`。

### 方式二：手动分别启动

```bash
# 1. 启动后端
cd backend
mvn spring-boot:run

# 2. 启动前端（新开终端）
cd frontend
npm install
npm run dev
```

## 测试与构建

```bash
# 后端单元测试（默认跳过带 @Tag("live") 的线上探针）
cd backend
mvn test
mvn package

# 前端单元测试与生产构建
cd frontend
npm test
npm run build
```

## 公网部署与安全配置

公网部署时**务必关闭本机免登录模式**：

| 环境变量 | 默认值 | 公网部署建议 | 说明 |
|---|---|---|---|
| `AUTH_LOCAL_MODE` | `true` | **`false`** | 公网部署必须设 `false`，关闭匿名回退，未登录请求返回 `401` |
| `SYSTEM_WEB_URL` | 空 | `https://your-domain` | 配置后 WxPusher 支持推送内嵌网页卡片（末尾不带 `/`） |
| `INITIAL_ADMIN_PASSWORD` | 空 | 12~64 位强密码 | 仅首次启动自动初始化 `admin` 账号；留空则自行在网页注册 |
| `XIAOXIAO_FALLBACK_OWNER_TOKEN` | `true` | 按需设置 | 是否允许未配置晓晓令牌的用户回退使用站长令牌 |
| `XIAOXIAO_TOKEN` | 空 | 可选 | 全局兜底晓晓 `xx-token`（用户也可各自在页面绑定） |

部署细节请参考 [deploy/README.md](deploy/README.md)（systemd + Nginx 裸跑方案）或 `deploy/docker-备选/`（Docker Compose + Caddy 自动 HTTPS 方案）。

## 免责声明

- 本项目仅供技术学习与个人本地使用，请勿用于高频恶意爬取或商业滥用。
- 抓包所得的小程序令牌（`token` / `xx-token`）与 WxPusher `SPT_` 属于个人敏感凭据，切勿泄露或提交到公开代码仓库。
