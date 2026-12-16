<script setup lang="ts">
import {ref,onMounted} from 'vue'
import {ElButton,ElInput,ElConfigProvider,ElMessage} from 'element-plus'
import zhCn from 'element-plus/es/locale/lang/zh-cn'
import Shell from './Shell.vue'
import {User,Lock} from '@element-plus/icons-vue'
import {useSession} from './session'
const auth=useSession()
const ready=ref(false), busy=ref(false), username=ref(''), password=ref(''), error=ref('')
onMounted(async()=>{
  try {await auth.restore()}
  catch(e){
    const message=(e as Error).message
    if(message!=='请登录')error.value=message.includes('重新登录')?message:'连接失败，请启动后端并刷新'
  }
  finally{ready.value=true}
})
async function submit(){
  if(busy.value)return
  busy.value=true
  try{await auth.login(username.value.trim(),password.value);password.value='';error.value=''}
  catch(e){error.value=(e as Error).message}
  finally{busy.value=false}
}
async function logout(){
  try{await auth.logout();ElMessage.closeAll();username.value=''}
  catch{ElMessage.error('未能退出，请刷新重试')}
}
</script>
<template>
<ElConfigProvider :locale="zhCn">
  <div v-if="!ready" class="center">正在连接监管平台…</div>
  <main v-else-if="!auth.user" class="login">
    <div class="hero">
      <div class="brand"><img src="/favicon.svg" alt=""><span>海渔通</span></div>
      <div class="intro"><small>广东沿海 · 智慧渔业</small><h1>渔船管理与<br>渔业安全生产监管平台</h1></div>
    </div>
    <div class="center">
      <form @submit.prevent="submit">
        <h2>登录工作台</h2>
        <p class="muted">使用平台分配的账号登录</p>
        <label>账号<ElInput v-model="username" autocomplete="username" size="large" :prefix-icon="User" placeholder="请输入账号" required/></label>
        <label>密码<ElInput v-model="password" type="password" autocomplete="current-password" size="large" :prefix-icon="Lock" placeholder="请输入密码" show-password required/></label>
        <p v-if="error" role="alert">{{error}}</p>
        <ElButton class="enter" type="primary" size="large" native-type="submit" :loading="busy">登录</ElButton>
      </form>
    </div>
  </main>
  <Shell v-else :key="auth.user.id" @logout="logout"/>
</ElConfigProvider></template>

