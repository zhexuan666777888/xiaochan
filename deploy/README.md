# 小蚕惠生活 · 部署手册（Linux 服务器版）

> 目标机器：Ubuntu 22.04 / Debian 等 Linux 服务器（建议 2 核 2G 起步，公网 IP 示例记为 `YOUR_SERVER_IP`）。
> 部署形态：**JDK 17 裸跑后端 jar（systemd 守护）+ nginx 80 端口（前端静态 + /api 反代）**，无 Docker、无 MySQL。
> 部署完成后访问地址：**http://YOUR_SERVER_IP**（手机/微信直接打开）。
>
> 所有命令照抄即可。`#` 开头的是注释行，不用抄。
> Docker Compose 版部署物保留在 `deploy/docker-备选/`，想换 Docker 时再说。

---

## 部署架构（最终长这样）

```
浏览器/微信 ──> nginx (:80)
                ├── /           -> /opt/xiaocan/frontend  (前端静态文件)
                ├── /api/       -> 127.0.0.1:10234        (后端 jar, systemd 守护)
                └── 其他路径     -> index.html (SPA 回退)

后端 jar 出网调小蚕/晓晓/歪麦上游接口（服务器出网需可访问对应 API）
H2 数据库文件：/opt/xiaocan/data/  （每天 3:30 自动备份到 data/backups/）
```

## 目录结构（本机 → 服务器的对应关系）

```
本机 <PROJECT_ROOT>\deploy\    服务器 /opt/xiaocan\
├── backend\xiaocan.jar       ->   /opt/xiaocan/backend/xiaocan.jar
├── frontend\dist\*           ->   /opt/xiaocan/frontend\*
├── nginx-xiaocan.conf        ->   /etc/nginx/sites-available/xiaocan
├── xiaocan.service           ->   /etc/systemd/system/xiaocan.service
└── README.md                 （本手册，不用上传）
```

---

## 第 0 步：先盘 80 端口（这台机器之前可能装过 web 服务）

SSH 登录服务器（云控制台网页终端或 `ssh root@YOUR_SERVER_IP`），逐条执行：

```bash
# 谁在监听 80 端口？
ss -tlnp | grep ':80 '
```

- 如果输出里有 **nginx** → 好，复用它，继续下一步；
- 如果是 **apache2** → `systemctl stop apache2 && systemctl disable apache2 && apt remove -y apache2`；
- 如果什么都没有 → 更干净，第 2 步装 nginx 即可。

再确认 nginx 是否在运行：

```bash
systemctl status nginx --no-pager | head -5
```

## 第 1 步：装 JDK 17 + nginx（如果没有）+ 2G swap

```bash
apt update
apt install -y openjdk-17-jre-headless nginx
java -version    # 应显示 17.x
```

加 2G swap 防内存不足时进程被杀（一次性操作）：

```bash
fallocate -l 2G /swapfile && chmod 600 /swapfile && mkswap /swapfile && swapon /swapfile
echo '/swapfile none swap sw 0 0' >> /etc/fstab
free -h    # Swap 一行应显示 2.0Gi
```

## 第 2 步：上传部署文件（本机 PowerShell 执行）

```powershell
# 在本机 PowerShell 里执行（会提示输服务器密码）
ssh root@YOUR_SERVER_IP "mkdir -p /opt/xiaocan/backend /opt/xiaocan/frontend"
scp <PROJECT_ROOT>\backend\target\xiaocan.jar root@YOUR_SERVER_IP:/opt/xiaocan/backend/
scp -r <PROJECT_ROOT>\frontend\dist\* root@YOUR_SERVER_IP:/opt/xiaocan/frontend/
scp <PROJECT_ROOT>\deploy\nginx-xiaocan.conf root@YOUR_SERVER_IP:/etc/nginx/sites-available/xiaocan
scp <PROJECT_ROOT>\deploy\xiaocan.service root@YOUR_SERVER_IP:/etc/systemd/system/xiaocan.service
```

> jar 约 45MB，等进度条走完再继续。

## 第 3 步：配置 nginx（服务器上执行）

```bash
ln -sf /etc/nginx/sites-available/xiaocan /etc/nginx/sites-enabled/xiaocan
rm -f /etc/nginx/sites-enabled/default    # 移除默认站点，释放 80 端口给我们的配置
nginx -t                                  # 必须显示 syntax is ok / test is successful
systemctl reload nginx
```

验证：浏览器打开 `http://YOUR_SERVER_IP` —— 此时后端还没起，页面应能打开但接口报错，正常。

## 第 4 步：systemd 启动后端

```bash
systemctl daemon-reload
systemctl enable --now xiaocan      # 启动 + 开机自启
sleep 15
systemctl status xiaocan --no-pager | head -8   # 应显示 active (running)
```

看后端日志（两种都行）：

```bash
journalctl -u xiaocan -f            # systemd 标准输出（Ctrl+C 退出）
tail -f /opt/xiaocan/logs/info.log  # 应用日志文件
```

## 第 5 步：上线自检清单

- [ ] 浏览器打开 `http://YOUR_SERVER_IP`，首页正常、六个页签都能点
- [ ] **公网安全验证（重要）**：不带 token 应被拒——
  `curl -s -X POST http://127.0.0.1/api/xiaochan/query -H "Content-Type: application/json" -d '{}' -o /dev/null -w "%{http_code}\n"`
  应输出 **401**（若是 200，说明 `AUTH_LOCAL_MODE=false` 没生效，检查 xiaocan.service 是否正确上传并 `daemon-reload`）
- [ ] 页面右上角注册一个新用户（SPT 扫码 → 验证码 → 注册），能正常登录使用
- [ ] 叠加页「数据源」健康条正常；小蚕页签有数据（或显示"上游受限"提示条而非空白）
- [ ] 手机浏览器 / 微信里打开 `http://YOUR_SERVER_IP`，各页签正常（微信内打开 http 链接如有风险提示，属正常现象，见 FAQ）
- [ ] 次日早上后 `ls /opt/xiaocan/data/backups/` 出现自动备份

## 日常运维

```bash
systemctl restart xiaocan           # 重启后端
systemctl stop xiaocan              # 停止
journalctl -u xiaocan -n 200        # 看最近 200 行日志
systemctl status nginx              # nginx 状态
```

**更新版本**（本机重新构建后）：

```powershell
# 前提：本机先 cd frontend && npm run build
scp <PROJECT_ROOT>\backend\target\xiaocan.jar root@YOUR_SERVER_IP:/opt/xiaocan/backend/
scp -r <PROJECT_ROOT>\frontend\dist\* root@YOUR_SERVER_IP:/opt/xiaocan/frontend/
```
```bash
# 服务器上（前端刷新浏览器即生效；后端要重启）
systemctl restart xiaocan
```

## 备份与到期提醒 ⚠️

- 数据库**每天 3:30 自动备份**到 `/opt/xiaocan/data/backups/`（程序保留最近 30 份）。
- 手动立即备份：`cp -r /opt/xiaocan/data /root/data-backup-$(date +%F)`

## 以后买域名升 HTTPS（可选，5 分钟）

1. 域名 A 记录指向 `YOUR_SERVER_IP`（国内服务器需已备案）；
2. 服务器执行：`apt install -y certbot python3-certbot-nginx && certbot --nginx -d 你的域名`（自动改 nginx 配置+自动续期）；
3. 改 `/etc/systemd/system/xiaocan.service` 里 `SYSTEM_WEB_URL=https://你的域名`，`systemctl daemon-reload && systemctl restart xiaocan`。

## FAQ

**Q：微信里打开 http://YOUR_SERVER_IP 提示"非微信官方页面/风险"？**
→ 纯 IP + HTTP 的正常现象，点"继续访问"即可。升级域名 + HTTPS 后消失（见上节）。

**Q：curl 测接口返回 401？**
→ 这是**正确行为**：公网模式拒绝了匿名请求。正常使用时前端会带 token。

**Q：后端起不来？**
→ `journalctl -u xiaocan -n 50` 看报错；最常见是 jar 没上传成功（文件大小应为 ~45MB）或 80 端口被别的服务占着。

**Q：想改公网地址/换端口？**
→ 改 `/etc/systemd/system/xiaocan.service` 里的 `SYSTEM_WEB_URL`（微信推送卡片用它），改完 `systemctl daemon-reload && systemctl restart xiaocan`。
