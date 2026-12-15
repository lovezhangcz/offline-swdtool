<template>
  <view class="screen">
    <view class="row top">
      <text class="title">SWD 烧录助手</text>
      <view class="pill" :class="{live:s.connected}"><view class="dot"/>{{ s.connected ? 'USB 已连接' : '未连接' }}</view>
    </view>

    <view class="console">
      <image class="board" mode="aspectFit" src="/static/board.svg" />
      <view class="eyebrow">当前镜像 · 成功烧录</view>
      <view class="counter"><text class="digits" :class="{small:s.count > 99999}">{{ s.connected && s.count >= 0 && s.op !== 'upload' ? s.count : '—' }}</text> 次</view>
      <view class="row status">
        <view class="indicator" :class="tone" />
        <view class="reading">
          <view class="state">{{ stateText }}</view>
          <view class="detail">{{ detail }}</view>
        </view>
        <button v-if="s.permission" class="retry" @click="call('retry')">授权</button>
      </view>
      <view v-if="s.state === 2 && s.length" class="track"><view :style="{width: Math.min(100, 100*s.progress/s.length)+'%'}"/></view>
    </view>

    <view class="panel">
      <view class="row">
        <text class="heading">设备离线镜像</text>
        <text class="tag" :class="{live:s.valid}">{{ s.connected ? s.valid ? '已装载' : '无镜像' : '待读取' }}</text>
      </view>
      <template v-if="s.valid">
        <view class="row meta"><text>{{ chip(s.chip) }}</text><text>{{ bytes(s.length) }}</text></view>
        <view class="row meta mono"><text>@ 0x{{ hex(s.load) }}</text><text>CRC32 {{ hex(s.crc) }}</text></view>
      </template>
      <view class="row capacity">
        <text>{{ s.connected ? '镜像区容量 ' + bytes(s.capacity) : '连接后自动读取镜像与次数' }}</text>
        <button class="secondary" :disabled="!available || !s.valid" @click="confirm('program')">烧录目标板</button>
      </view>
    </view>

    <view class="panel">
      <view class="row">
        <text class="heading">下载固件</text>
        <text class="formats">BIN / HEX / IHX / AESBIN</text>
      </view>
      <button class="choose row" :class="{chosen:file}" :disabled="!!s.op" @click="call('pick')">
        <image src="/static/file.svg" class="folder"/>
        <text class="filename">{{ s.op === 'import' ? '正在读取…' : file ? file.name : '选择手机文件' }}</text>
        <text class="change">{{ file ? '更换' : '›' }}</text>
      </button>
      <template v-if="file">
        <view class="row meta"><text>{{ chip(file.chip) }}</text><text>{{ bytes(file.length) }}{{ file.size > file.length ? ' + 68 B' : '' }}</text></view>
        <view class="row meta mono"><text>@ 0x{{ hex(file.load) }}</text><text>CRC32 {{ hex(file.crc) }}</text></view>
      </template>
      <view v-else class="hint">也可在微信中打开固件，点「…」→「用其他应用打开」，选择「SWD 烧录助手」。</view>
      <view v-if="oversize" class="notice bad">含尾部共 {{ bytes(file.size) }}，超出镜像区容量</view>
      <view v-else-if="s.message" class="notice" :class="{bad:s.error}">{{ s.message }}</view>
      <view v-if="s.op === 'upload'" class="track"><view :style="{width:s.percent+'%'}"/></view>
      <button class="primary" :disabled="!available || !file || oversize" @click="confirm('upload')">{{ uploadText }}</button>
    </view>
    <view class="foot">{{ s.connected ? 'USB CDC  ·  0483:' + hex(s.pid).slice(-4) + version(s.version) + (s.online === 0 ? '  ·  等待心跳' : '') : 'STM32F103  ·  SWDTOOL' }}</view>
  </view>
</template>

<script setup>
import { computed, ref } from 'vue'
import { onShow, onHide, onUnload } from '@dcloudio/uni-app'
// #ifdef APP-PLUS
import { swdCall } from '@/uni_modules/swd-usb'
// #endif

const s = ref({ link: '正在查找烧录器' })
const file = computed(() => s.value.file)
const available = computed(() => s.value.connected && !s.value.op && s.value.state !== 2)
const oversize = computed(() => file.value && s.value.connected && file.value.size > s.value.capacity)
const hex = n => ('00000000' + Number(n).toString(16).toUpperCase()).slice(-8)
const version = n => n < 0 ? '' : '  ·  v' + (n < 1000 ? n :
  [Math.floor(n / 10000), Math.floor(n / 100) % 100, n % 100].join('.'))
const bytes = n => n % 1024 === 0 && n > 0 ? (n / 1024) + ' KiB' : n + ' B'
const chip = n => n === -1 || n === 0xffffffff ? '未指定芯片' :
  ['自动识别','STM32F1','GD32F103/F1x0','GD32F303','STM32F4','APM32-M4'][n] || '芯片 0x' + hex(n)
const errors = ['未知错误','SWD 连接失败','目标 ID 不符','停机失败','FPEC 解锁失败','读写保护',
  '擦除失败','写入失败','CRC 不一致','无镜像','算法失败','超出目标 Flash 容量','参数错误','镜像为 HEX 文本']
const stateText = computed(() => {
  const d = s.value
  if (!d.connected) return d.permission ? '等待 USB 授权' : '等待连接'
  if (d.op === 'upload') return '正在更新离线镜像'
  return ['暂无离线镜像','待命','目标板烧录中','烧录成功','烧录失败'][d.state] || '未知状态'
})
const tone = computed(() => !s.value.connected ? '' : s.value.state === 4 ? 'red' :
  s.value.state === 2 || s.value.op === 'upload' ? 'amber' : 'green')
const detail = computed(() => {
  const d = s.value
  if (!d.connected) return d.link
  if (d.op === 'upload') return '请保持前台，勿拔出 USB'
  if (d.state === 4) return (errors[d.code] || '设备错误') + ' (' + d.code + ')，请拔出目标板'
  return ['请选择固件并写入烧录器','接入目标板后将自动烧录','已烧录 ' + bytes(d.progress),'请拔出目标板'][d.state] || d.link
})
const uploadText = computed(() => s.value.op === 'upload' ?
  (s.value.percent === 100 ? '正在校验镜像…' : '正在写入 ' + s.value.percent + '%') : '写入烧录器')

function call(action, token = '') {
  // #ifdef APP-PLUS
  try {
    s.value = JSON.parse(swdCall(action, token))
  } catch (e) {
    s.value = { link: '请使用包含 swd-usb 的 Android 自定义基座或安装包' }
  }
  // #endif
  // #ifndef APP-PLUS
  s.value = { link: '请在 Android 安装包中连接 USB' }
  if (action === 'pick') uni.showToast({ title: '请在 Android 端选择固件', icon: 'none' })
  // #endif
}
function confirm(action) {
  const { revision, file, crc } = s.value
  const upload = action === 'upload'
  uni.showModal({
    title: upload ? '确认写入烧录器？' : '确认烧录目标板？',
    content: upload ? file.name + '\nCRC32 ' + hex(file.crc) +
      '\n开始写入会覆盖原镜像并清零烧录次数。请先拔出目标板，避免自动烧录。' :
      '将使用设备内的离线镜像（CRC32 ' + hex(crc) + '）重新烧录当前目标板。',
    confirmText: upload ? '确认写入' : '开始烧录',
    confirmColor: '#087c74',
    success: r => { if (r.confirm) call(action, revision) }
  })
}
let timer
function stop() { clearInterval(timer) }
onShow(() => {
  stop()
  call('read')
  timer = setInterval(() => call('read'), 300)
})
onHide(stop)
onUnload(stop)
</script>

<style scoped>
.screen{max-width:580px;margin:auto;padding:0 32rpx calc(32rpx + env(safe-area-inset-bottom));padding-top:var(--status-bar-height)}
.row,.pill,.counter{display:flex;align-items:center;justify-content:space-between}
.top{padding:34rpx 2rpx}
.title{font-size:39rpx;font-weight:750;letter-spacing:-1rpx}
.pill,.tag{font-size:23rpx;font-weight:550;color:#657682;background:#e1e9ef;padding:9rpx 19rpx;border-radius:32rpx}
.dot,.indicator{height:13rpx;width:13rpx;border-radius:50%;background:currentColor;margin-right:12rpx}
.live{color:#007566;background:#d9f4ed}
.console{position:relative;background:linear-gradient(112deg,#10293c,#123747);color:white;overflow:hidden;padding:38rpx 36rpx 32rpx;border-radius:34rpx;box-shadow:0 12rpx 32rpx #153b501c}
.board{position:absolute;width:47%;height:200rpx;top:11rpx;right:8rpx}
.eyebrow,.counter,.detail{color:#bbd1db;font-size:25rpx}
.counter{position:relative;justify-content:flex-start;align-items:baseline;margin:8rpx 0 25rpx}
.digits{font-size:84rpx;color:white;font-weight:650;line-height:1.25;margin-right:16rpx;font-variant-numeric:tabular-nums}
.small{font-size:46rpx;line-height:105rpx}
.status{justify-content:flex-start;border-top:1px solid #ffffff26;padding-top:25rpx}
.indicator{flex:none;color:#a5b5bf;width:18rpx;height:18rpx;box-shadow:0 0 0 9rpx #ffffff0f;margin:0 28rpx 0 10rpx}
.green{color:#48e8bf}.red{color:#ff776e}.amber{color:#ffbc55}
.reading{flex:1}.state{font-size:31rpx;font-weight:600}.detail{margin-top:6rpx;font-size:24rpx}
.retry{padding:12rpx 24rpx;color:#124941;background:#6dedcc}
.panel{margin-top:26rpx;border-radius:30rpx;background:white;padding:32rpx;box-shadow:0 4rpx 15rpx #1e364706}
.heading{font-size:32rpx;font-weight:bold}
.tag{padding:6rpx 16rpx}
.meta,.capacity,.hint,.formats,.foot{font-size:24rpx;color:#657985}
.meta{margin-top:21rpx;color:#33505f}
.mono{font-family:monospace;margin-top:10rpx;font-size:23rpx}
.capacity{margin-top:26rpx;padding-top:23rpx;border-top:1px solid #ebf0f3;gap:12rpx}
.secondary{background:#e2f5f0;color:#036c62;white-space:nowrap;padding:15rpx 22rpx;font-size:25rpx;border-radius:16rpx}
.secondary[disabled]{background:#f1f5f7;color:#8ca0ac}
.formats{font-size:21rpx;letter-spacing:.3rpx}
.choose{padding:27rpx 25rpx;border:1px dashed #76bfb3;border-radius:20rpx;background:#f2fbf8;color:#06756a;margin-top:28rpx;text-align:left}
.folder{width:52rpx;height:52rpx;flex:none}
.filename{flex:1;word-break:break-all;margin:0 20rpx;font-size:28rpx}
.change{font-size:39rpx;line-height:1}.chosen .change{font-size:24rpx}
.hint,.notice{margin-top:20rpx;line-height:1.65}
.notice{color:#077065;font-size:25rpx}.bad{color:#bd372c}
.track{margin-top:22rpx;height:10rpx;border-radius:10rpx;overflow:hidden;background:#b4cbd65c}
.track view{height:100%;background:#1ac9a6}
.primary{background:#087c74;color:white;padding:25rpx;margin-top:26rpx;font-size:30rpx}
.foot{text-align:center;letter-spacing:2rpx;font:22rpx monospace;margin-top:32rpx}
</style>
