<script setup lang="ts">
import { ref } from 'vue'

// 教程内容源自项目根目录《邀请码使用教程.md》《抓包获取token教程.md》（2026-09-30 定稿），
// 图片放在 public/guide/（构建时原样进 dist）。注意不要放 public/tutorial/——
// dist/tutorial/ 目录会和 /tutorial 路由同名，nginx try_files 会命中目录直接 403。
const activeGuide = ref<'newbie' | 'capture'>('newbie')

const posters = [
  {
    no: '①',
    usage: '小蚕满减',
    poster: '「小豆」',
    img: '/guide/35a23c897bcd9e741fbc83f30b5e5728.jpg',
    alt: '小豆·外卖免费吃',
  },
  {
    no: '②',
    usage: '小蚕赏金（美团赏金/比例返现）',
    poster: '「美团返返」',
    img: '/guide/8a0c15ac2a3c5761d129bcc6e6b2854e.jpg',
    alt: '美团返返',
  },
  {
    no: '③',
    usage: '晓晓（返利+满减，一码两用）',
    poster: '「晓晓优选」',
    img: '/guide/b3ac5afbf6278b395741c423f6888f2b.jpg',
    alt: '晓晓·最低0元吃外卖',
  },
  {
    no: '④',
    usage: '歪麦（赏金+满减，一码两用）',
    poster: '「歪麦霸王餐」',
    img: '/guide/b643b3266f740ebe8ca01f3a89d218be.jpg',
    alt: '歪麦·免费吃霸王餐',
  },
]
</script>

<template>
  <div class="tutorial-page">
    <header class="tutorial-hero">
      <span class="hero-chip">📘 使用指南</span>
      <h1>使用教程</h1>
      <p>先扫码注册，再照着配好提醒——两分钟上手，白吃不迷路。</p>
    </header>

    <!-- 分段切换：新人上手 / 抓包绑 Token -->
    <div class="guide-switch" role="tablist">
      <button
        type="button"
        class="switch-btn"
        :class="{ active: activeGuide === 'newbie' }"
        @click="activeGuide = 'newbie'"
      >新人上手</button>
      <button
        type="button"
        class="switch-btn"
        :class="{ active: activeGuide === 'capture' }"
        @click="activeGuide = 'capture'"
      >抓包绑 Token</button>
    </div>

    <!-- ==================== 新人上手 ==================== -->
    <div v-if="activeGuide === 'newbie'" class="guide-body">
      <section class="t-card">
        <h2>第 0 步：注册账号（10 秒）</h2>
        <p class="t-lead">
          打开网站先<b>注册一个账号</b>（用户名 + 密码），登录后才能使用各页签。注册好之后，
          微信推送（SPT）、歪麦/晓晓令牌都在右上角「<b>账号</b>」弹窗里按需绑定，不用一次配完。
        </p>
      </section>

      <section class="t-card">
        <h2>一、哪个功能扫哪张码（核心对照表）</h2>
        <p class="t-lead">
          <code>yaoqingma</code> 文件夹里的四张海报 = 四个平台的账号入口；小蚕惠生活系统 =
          帮你盯活动、算价格、微信提醒你下单。
        </p>
        <div class="table-scroll">
          <table>
            <thead>
              <tr><th>你想用的功能</th><th>扫这张海报</th><th>注册后拿到什么</th></tr>
            </thead>
            <tbody>
              <tr><td><b>小蚕满减</b></td><td>「小豆·外卖免费吃」</td><td>免单卡，0元吃外卖（每天限量1000份，限新客）</td></tr>
              <tr><td><b>小蚕赏金</b>（美团赏金/比例返现）</td><td>「美团返返」</td><td>每单秒返现，外卖&amp;团购都能返</td></tr>
              <tr><td><b>晓晓</b>（返利+满减，一码两用）</td><td>「晓晓·最低0元吃外卖」</td><td>免单卡，最低0元吃外卖（每天限量1000份，限新客）</td></tr>
              <tr><td><b>歪麦</b>（赏金+满减，一码两用）</td><td>「歪麦·免费吃霸王餐」</td><td>霸王餐资格，覆盖美团/饿了么/京东（每天限量1000份，限新客）</td></tr>
            </tbody>
          </table>
        </div>
        <p class="t-note">要用系统里哪个页签，就扫对应那张海报，微信「扫一扫」识别即可。四张码原图如下：</p>
        <div class="poster-list">
          <div v-for="p in posters" :key="p.img" class="poster-item">
            <p class="poster-caption"><b>{{ p.no }} {{ p.usage }}</b> → 扫{{ p.poster }}：</p>
            <img :src="p.img" :alt="p.alt" loading="lazy" />
          </div>
        </div>
        <ul class="t-list">
          <li>扫码后微信授权手机号登录就算注册完成，小程序里<b>先把收货地址/定位填好</b>。</li>
          <li>免单卡/霸王餐<b>限新注册用户</b>，注册过的号扫了不发货；美团返返老号也能扫。</li>
          <li>"每天限量1000份"，早点领。</li>
        </ul>
      </section>

      <section class="t-card">
        <h2>二、打开系统第一件事：先选自己的地址</h2>
        <p class="t-lead">
          活动列表、叠加配对、监控，全部是<b>按你选的地址</b>算的，没选地址什么都出不来（操作时会弹"请先选择地址"）：
        </p>
        <ol class="t-list">
          <li>首页顶部地址栏 → 点开选地址；还没有地址就进「<b>地址管理</b>」页 → 搜索框输入小区/写字楼/门店附近的地标名 → 添加并选中；</li>
          <li>也可以点「定位」让浏览器自动定位（手机上建议手动搜地址，定位更准）；</li>
          <li>选好地址后，打开「叠加」就能查看附近的满减和比例返组合。</li>
        </ol>
        <p class="t-warn">注意别搞混：<b>小程序里的收货地址</b>管外卖送到哪；<b>系统里选的地址</b>管给你看哪片区的活动，两个都要填自己常用的。</p>
      </section>

      <section class="t-card">
        <h2>三、查看同店叠加优惠</h2>
        <p class="t-lead">
          「全部叠加」展示所有价位，点开同店方案可以对比净付和名额。想看预估净付为零或有结余的方案，选「仅 0 元免单」。
        </p>
        <ul class="t-list">
          <li>满减来自<b>小蚕、歪麦或晓晓</b>。</li>
          <li>比例返现来自<b>美团返返、歪麦或晓晓</b>。</li>
        </ul>
        <p class="t-warn">
          下单前，请在卡片对应的两个渠道确认名额、报名要求和优惠能否同享。实际返现以平台规则为准。
        </p>
      </section>

      <section class="t-card">
        <h2>四、下单铁律：先报名，再下单</h2>
        <ul class="t-list">
          <li><b>凡是比例返现类活动（小蚕赏金、歪麦赏金、晓晓返利），必须先在小程序里报名，再下单</b>。顺序反了、不报名直接下单，这单的返现就没了。</li>
          <li>满减类活动不报名也能用，但<b>推荐养成习惯：所有活动一律先报名再下单</b>，稳赚不亏。</li>
          <li>返现到账后在小程序里<b>提现到微信</b>即可（美团返返流程：报名 → 下单 → 返现到账 → 提现到微信）。</li>
        </ul>
      </section>

      <section class="t-card">
        <h2>五、绑定微信提醒（WxPusher，2分钟）</h2>
        <p class="t-lead">活动出现时直接推到你微信，不用一直刷网页：</p>
        <ol class="t-list">
          <li>点右上角「<b>账号 / 微信推送</b>」→ 微信推送页签；</li>
          <li>用<b>微信扫描弹窗里的二维码</b>，得到一串 <code>SPT_</code> 开头的令牌（会自动复制）；</li>
          <li>粘贴到输入框 → 按提示填微信里收到的<b>验证码</b> → 绑定完成。</li>
        </ol>
        <p class="t-warn">⚠️ 别填成 <code>UID_</code> 开头的——那是 WxPusher 后台账号 ID，系统只认 <code>SPT_</code> 开头的极简推送令牌。</p>
      </section>

      <section class="t-card">
        <h2>六、挂监控（命中自动提醒）</h2>
        <p class="t-lead">「监控」页 → 新建监控，三种类型按需选：</p>
        <div class="table-scroll">
          <table>
            <thead>
              <tr><th>监控类型</th><th>什么时候提醒你</th><th>适合</th></tr>
            </thead>
            <tbody>
              <tr>
                <td><b>叠加优惠（满减 + 比例返）</b></td>
                <td>默认提醒预估净付 ≤ 10 元的可抢方案。可调整上限或选「仅 0 元免单」。</td>
                <td>免单和低价提醒</td>
              </tr>
              <tr><td><b>最小实付</b></td><td>指定门店实付低过阈值</td><td>盯某一家的价格</td></tr>
              <tr><td><b>门店关键字</b></td><td>关键字命中的门店出新活动</td><td>找特定店</td></tr>
            </tbody>
          </table>
        </div>
        <p class="t-lead">
          再选门店类型、监控地址、生效时段 → 保存。命中后推送到微信（前提：第五节绑好了）。收到提醒 → 去对应小程序<b>先报名 → 再下单</b>。
        </p>
      </section>

      <section class="t-card">
        <h2>七、歪麦 / 晓晓还要绑 token（一次性）</h2>
        <ul class="t-list">
          <li>小蚕满减、小蚕赏金<b>不用绑</b>，开箱即用。</li>
          <li>歪麦、晓晓需要抓包拿登录 token：详细步骤见本页「<b>抓包绑 Token</b>」标签，抓到后到「账号」弹窗对应页签粘贴 → 保存并验证。</li>
          <li>不绑的后果：歪麦只能看两页数据、晓晓显示的是假数据占位，监控也不准。</li>
        </ul>
      </section>

      <section class="t-card">
        <h2>常见问题</h2>
        <dl class="faq">
          <dt>Q：系统里的"0元免单"和海报上的"免单卡"是一回事吗？</dt>
          <dd>不是。免单卡是平台发给<b>新用户</b>的券；系统的"0元免单"是满减+返现叠加后<b>净付0元甚至倒赚</b>的活动，老用户照样能玩。</dd>
          <dt>Q：注册过某平台，还有必要扫吗？</dt>
          <dd>福利没了，但账号照样用于配对、抓包绑 token 和监控，该扫还是扫。</dd>
          <dt>Q：提示 token 已失效？</dt>
          <dd>按「抓包绑 Token」教程重抓一次，粘进对应页签换新即可。</dd>
        </dl>
        <p class="t-warn">
          <b>安全提醒</b>：抓包得到的 token 等于你在对应平台的登录钥匙，<b>不要截图发群、不要发给任何人</b>，只在本机配合本系统使用。
        </p>
      </section>
    </div>

    <!-- ==================== 抓包绑 Token ==================== -->
    <div v-else class="guide-body">
      <section class="t-card">
        <h2>抓包获取小程序 Token（歪麦 / 晓晓）</h2>
        <p class="t-lead">
          适用于<b>歪麦霸王餐</b>、<b>晓晓优选</b>两个微信小程序的登录 token 获取。歪麦、晓晓各抓一次，互不通用。
        </p>
        <div class="principle-box">
          <b>原理（一句话）</b>：小程序联网时会把<b>登录令牌（token）放在请求头里</b>发给服务器；抓包工具在中间看住这些请求，把
          token 复制出来。我们的系统拿着它，就能以你的账号身份调用平台接口，帮你看活动、算价格、做监控。
        </div>
      </section>

      <section class="t-card">
        <h2>开始前的准备</h2>
        <ul class="t-list">
          <li>电脑上装好<b>微信 Windows 版</b>并已登录（抓包是在电脑微信里打开小程序，不用手机）。</li>
          <li>拿到两个脚本：<code>开启抓包.bat</code> 和 <code>关闭抓包.bat</code>。</li>
        </ul>
        <div class="table-scroll">
          <table>
            <thead><tr><th>脚本</th><th>作用</th></tr></thead>
            <tbody>
              <tr><td><code>开启抓包.bat</code></td><td>一键把系统代理指向抓包工具（127.0.0.1:9000）+ 启动 Reqable</td></tr>
              <tr><td><code>关闭抓包.bat</code></td><td>关闭 Reqable + 恢复网络（自动按安全顺序执行）</td></tr>
            </tbody>
          </table>
        </div>
        <p class="t-lead">
          为什么要脚本：抓包工具靠"系统代理"截获流量，代理没开小程序的请求就抓不到。脚本把这件事自动化了，<b>不用也不需要手动去
          Windows 设置里改代理</b>。
        </p>
      </section>

      <section class="t-card">
        <h2>第 1 步：开启抓包</h2>
        <p class="t-lead">双击 <code>开启抓包.bat</code>，黑窗口里看到这两行就成功了：</p>
        <pre class="t-code">[1/2] 系统代理已开启（127.0.0.1:9000）
[2/2] Reqable 已启动。</pre>
        <p class="t-lead">
          黑窗口按任意键关掉没关系，<b>Reqable 的窗口要保持开着</b>（窗口里是一个请求列表，先不用管）。
        </p>
      </section>

      <section class="t-card">
        <h2>第 2 步：让小程序发请求</h2>
        <p class="t-lead">
          在<b>电脑微信</b>里打开目标小程序（搜索"歪麦霸王餐"或"晓晓优选"），随便做几个操作让它联网：
        </p>
        <ul class="t-list">
          <li>进入首页（首次打开必发一批请求）</li>
          <li>切换排序、切换页签、下拉刷新</li>
        </ul>
        <p class="t-lead">只要列表动了就是请求发出去了。</p>
      </section>

      <section class="t-card">
        <h2>第 3 步：在 Reqable 里找到 token</h2>
        <ol class="t-list">
          <li>回到 Reqable 窗口。中间的请求列表<b>最新的在最底部</b>——把列表<b>拉到最底下</b>。</li>
          <li>
            找同时满足这两个条件的请求：
            <ul>
              <li><b>应用程序列显示 <code>WeChatAppEx</code></b>（这是微信小程序的进程）；</li>
              <li>
                URL 是平台的 API 域名：
                <ul>
                  <li>抓歪麦 → <code>fz-gateway.waimaimingtang.com</code> 或 <code>wmapp-api-v2.waimaimingtang.com</code>（方法列多为 POST）</li>
                  <li>抓晓晓 → <code>xxyx-client-api.xiaoxiaoyouxuan.com</code></li>
                </ul>
              </li>
            </ul>
          </li>
          <li><b>不要选</b>：应用程序不是 WeChatAppEx 的（那是浏览器/QQ 等），<code>image.</code> 开头的（图片），<code>.css/.js/.png</code> 结尾的（静态资源）。</li>
          <li>找不到？用筛选：Reqable 顶部的筛选按钮里输入域名关键字（<code>waimaimingtang</code> 或 <code>xiaoxiaoyouxuan</code>），列表立刻只剩目标请求。</li>
          <li><b>双击</b>该请求打开详情（单击只是选中，要双击），点上方「<b>请求头</b>」标签。</li>
          <li>
            在请求头列表里找目标字段，复制它的<b>值</b>：
            <ul>
              <li>歪麦 → 名叫 <code>token</code> 的行，值是 32 位十六进制串，形如 <code>b24b3129aaaf...</code></li>
              <li>晓晓 → 名叫 <code>xx-token</code> 的行，值是长 Base64 串，形如 <code>e9h0d0xTmX+...=</code>（结尾通常有 =）</li>
            </ul>
          </li>
          <li>复制时从头选到尾，别多复制空格、别漏尾巴。</li>
        </ol>
      </section>

      <section class="t-card">
        <h2>第 4 步：保存到系统并验证</h2>
        <p class="t-lead">
          打开我们的网页 → 右上角「<b>账号</b>」→ 对应页签（<b>歪麦令牌</b> / <b>晓晓令牌</b>）→ 粘贴 → 点「<b>保存并验证</b>」。
        </p>
        <p class="t-lead">
          显示"<b>验证通过</b>"即完成。验证不通过 = 复制的值不对（可能是旧请求或复制残缺），回第 3 步挑<b>最新</b>那条重抓一次。
        </p>
      </section>

      <section class="t-card">
        <h2>第 5 步：收尾（必须做）</h2>
        <p class="t-warn">
          双击 <code>关闭抓包.bat</code>。它会先关抓包工具、再恢复系统代理，之后电脑网络恢复正常。抓完不关、又手动关掉抓包工具的话，所有联网软件都会断网——所以收尾一律用这个脚本。
        </p>
      </section>

      <section class="t-card">
        <h2>常见问题</h2>
        <dl class="faq">
          <dt>Q：列表里全是浏览器/QQ 的请求，没有小程序的？</dt>
          <dd>系统代理没生效。重新双击 <code>开启抓包.bat</code>，确认出现"系统代理已开启"，再回电脑微信切一下页签，请求就进来了。</dd>
          <dt>Q：找不到 API 请求？</dt>
          <dd>请求列表最新的在最底部，先确认拉到底了；还不行就用第 3 步的域名筛选。</dd>
          <dt>Q：双击请求没反应？</dt>
          <dd>单击只是选中，要<b>双击</b>才打开详情面板。</dd>
          <dt>Q：歪麦和晓晓的能混用吗？</dt>
          <dd>不能。两家的 token 互不通用，各抓各的、各贴各的页签（歪麦贴"歪麦令牌"，晓晓贴"晓晓令牌"）。</dd>
          <dt>Q：token 会过期吗？</dt>
          <dd>会。网页顶部弹「token 已失效」提示条时，按本教程重抓一次换新即可，两分钟的事。</dd>
          <dt>Q：小蚕满减 / 小蚕赏金要抓吗？</dt>
          <dd>不用，这两个页签开箱即用，系统已内置。</dd>
        </dl>
        <p class="t-warn">
          <b>安全提醒</b>：token 等于对应账号的登录钥匙，<b>不要截图发群、不要发给任何人</b>。它只能在自己电脑上配合本系统使用。
        </p>
      </section>
    </div>
  </div>
</template>

<style scoped>
.tutorial-page {
  max-width: 860px;
  margin: 0 auto;
  padding: 20px 16px 60px;
}

.tutorial-hero {
  text-align: center;
  padding: 18px 0 6px;
}

.tutorial-hero h1 {
  font-size: 26px;
  font-weight: 700;
  color: var(--xc-text, #1d1d1f);
  letter-spacing: 0.5px;
}

.hero-chip {
  display: inline-flex;
  align-items: center;
  padding: 5px 14px;
  border-radius: 999px;
  background: rgba(0, 113, 227, 0.08);
  color: #0071e3;
  font-size: 12.5px;
  font-weight: 600;
  letter-spacing: 0.3px;
  margin-bottom: 10px;
}

.tutorial-hero p {
  margin-top: 6px;
  font-size: 14px;
  color: #86868b;
}

/* 分段切换（学习通 Liquid Glass 玻璃槽） */
.guide-switch {
  display: flex;
  gap: 4px;
  width: fit-content;
  max-width: 100%;
  margin: 14px auto 20px;
  padding: 4px;
  background: rgba(255, 255, 255, 0.48);
  border: 1px solid rgba(255, 255, 255, 0.76);
  box-shadow:
    0 0 0 1px rgba(15, 23, 42, 0.05),
    inset 0 1px 0 rgba(255, 255, 255, 0.82);
  backdrop-filter: blur(18px);
  border-radius: 14px;
}

.switch-btn {
  border: 1px solid transparent;
  background: transparent;
  padding: 7px 22px;
  border-radius: 10px;
  font-size: 14px;
  font-weight: 500;
  color: rgba(15, 23, 42, 0.74);
  cursor: pointer;
  transition: all 200ms ease;
  white-space: nowrap;
}

.switch-btn.active {
  background: rgba(255, 255, 255, 0.86);
  border-color: rgba(255, 255, 255, 0.92);
  color: #0071e3;
  font-weight: 600;
  box-shadow:
    0 0 0 1px rgba(15, 23, 42, 0.07),
    inset 0 1px 0 #ffffff,
    0 4px 10px -2px rgba(15, 23, 42, 0.16);
}

/* 内容卡片 */
.guide-body {
  display: flex;
  flex-direction: column;
  gap: 14px;
}

.t-card {
  background: linear-gradient(165deg, rgba(255, 255, 255, 0.80) 0%, rgba(248, 250, 252, 0.66) 52%, rgba(241, 245, 249, 0.74) 100%);
  border-radius: 22px;
  padding: 20px 22px;
  border: 1px solid rgba(255, 255, 255, 0.86);
  box-shadow:
    0 0 0 1px rgba(15, 23, 42, 0.07),
    0 16px 32px -12px rgba(15, 23, 42, 0.14),
    0 6px 18px -6px rgba(15, 23, 42, 0.08),
    inset 0 1px 0 rgba(255, 255, 255, 0.96);
  transition: box-shadow 200ms ease, transform 200ms ease;
}

@media (hover: hover) {
  .t-card:hover {
    box-shadow:
      0 0 0 1px rgba(0, 122, 255, 0.16),
      0 24px 48px -12px rgba(15, 23, 42, 0.22),
      inset 0 1px 0 #ffffff;
    transform: translateY(-2px);
  }
}

@keyframes tRise {
  from {
    opacity: 0;
    transform: translateY(10px);
  }
  to {
    opacity: 1;
    transform: none;
  }
}

.t-card h2 {
  position: relative;
  padding-left: 12px;
  font-size: 17px;
  font-weight: 700;
  color: #1a1a2e;
  margin-bottom: 10px;
}

.t-card h2::before {
  content: '';
  position: absolute;
  left: 0;
  top: 3px;
  bottom: 3px;
  width: 4px;
  border-radius: 2px;
  background: linear-gradient(180deg, #007aff, #0066e8);
}

.t-lead {
  font-size: 14px;
  line-height: 1.75;
  color: #3a3a3c;
  margin: 6px 0;
}

.t-note {
  font-size: 13px;
  color: #86868b;
  margin: 10px 0 4px;
}

.t-list {
  margin: 8px 0;
  padding-left: 22px;
  font-size: 14px;
  line-height: 1.8;
  color: #3a3a3c;
}

.t-list ul {
  padding-left: 20px;
}

.t-warn {
  margin: 10px 0 2px;
  padding: 10px 14px;
  border-radius: 10px;
  background: #fff8e6;
  border: 1px solid #fdebb8;
  font-size: 13px;
  line-height: 1.7;
  color: #8a6116;
}

.principle-box {
  margin: 8px 0 2px;
  padding: 12px 14px;
  border-radius: 10px;
  background: #eaf3ff;
  border: 1px solid #d3e6fd;
  font-size: 13px;
  line-height: 1.7;
  color: #1d4ed8;
}

.t-code {
  margin: 10px 0;
  padding: 12px 14px;
  border-radius: 10px;
  background: #1e293b;
  color: #e2e8f0;
  font-family: Consolas, Menlo, monospace;
  font-size: 13px;
  line-height: 1.6;
  overflow-x: auto;
}

/* 表格：窄屏横向滚动 */
.table-scroll {
  margin: 10px 0;
  overflow-x: auto;
  -webkit-overflow-scrolling: touch;
  border-radius: 10px;
  border: 1px solid #eef0f3;
}

table {
  width: 100%;
  border-collapse: collapse;
  font-size: 13px;
  min-width: 480px;
}

th,
td {
  padding: 9px 12px;
  text-align: left;
  line-height: 1.6;
  border-bottom: 1px solid #f0f2f5;
  vertical-align: top;
}

th {
  background: #f8fafc;
  color: #64748b;
  font-weight: 600;
  white-space: nowrap;
}

tr:last-child td {
  border-bottom: none;
}

tbody tr:nth-child(even) td {
  background: #fafbfd;
}

/* 海报图：磁贴式卡片，图片带柔和投影 */
.poster-list {
  display: grid;
  grid-template-columns: repeat(2, 1fr);
  gap: 14px;
  margin: 12px 0;
}

.poster-item {
  background: #f8fafc;
  border: 1px solid #eef0f3;
  border-radius: 16px;
  padding: 12px;
}

.poster-caption {
  font-size: 13px;
  color: #3a3a3c;
  margin-bottom: 8px;
  text-align: center;
}

.poster-item img {
  width: 100%;
  max-width: 240px;
  margin: 0 auto;
  border-radius: 10px;
  border: 1px solid #eef0f3;
  box-shadow: 0 2px 12px rgba(0, 0, 0, 0.06);
  display: block;
}

/* FAQ */
.faq dt {
  font-size: 14px;
  font-weight: 600;
  color: #1a1a2e;
  margin-top: 12px;
}

.faq dd {
  margin: 4px 0 0;
  padding-left: 14px;
  font-size: 13px;
  line-height: 1.75;
  color: #3a3a3c;
  border-left: 3px solid #eaf3ff;
}

code {
  padding: 1px 6px;
  border-radius: 6px;
  background: rgba(0, 113, 227, 0.08);
  color: #0071e3;
  font-family: Consolas, Menlo, monospace;
  font-size: 0.92em;
}

/* 移动端 */
@media (max-width: 768px) {
  .tutorial-page {
    padding: 12px 12px 48px;
  }

  .tutorial-hero h1 {
    font-size: 22px;
  }

  .t-card {
    padding: 16px 14px;
    border-radius: 14px;
  }

  .t-card h2 {
    font-size: 15.5px;
  }

  .t-list,
  .t-lead {
    font-size: 13.5px;
  }

  .switch-btn {
    padding: 7px 16px;
    font-size: 13px;
  }

  .poster-list {
    grid-template-columns: 1fr;
    gap: 16px;
  }

  .poster-item img {
    max-width: 260px;
    margin: 0 auto;
  }
}
</style>
