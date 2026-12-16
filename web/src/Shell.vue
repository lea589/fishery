<script setup lang="ts">
import {provide,ref,computed,watch,onMounted,onUnmounted} from 'vue'
import {useRoute,useRouter} from 'vue-router'
import {ElBadge,ElButton,ElIcon,ElMessage} from 'element-plus'
import {Bell,Fold,Expand,SwitchButton} from '@element-plus/icons-vue'
import Profile from './Profile.vue'
import {pages} from './navigation'
import {useSession} from './session'
const session=useSession(), route=useRoute(), router=useRouter()
const links=computed(()=>pages.filter(p=>!p.meta.permission||session.user?.permissions.includes(p.meta.permission)))
const active=computed(()=>links.value.find(p=>p.path===route.path))
const profile=ref<InstanceType<typeof Profile>>()
provide('showProfile',()=>profile.value?.show())
watch([()=>route.path,()=>session.user],()=>{
  if(session.user&&route.path!=='/messages')session.summary().catch(()=>{session.unread=0})
},{immediate:true})
const compact=ref(false), mobile=ref(false)
defineEmits(['logout'])
watch([links,()=>route.path],()=>{
  mobile.value=false
  if(!active.value && links.value.length) router.replace(links.value[0].path)
},{immediate:true})
async function refresh(){
  try{await session.restore()}catch{if(session.user)ElMessage.warning('权限刷新失败，请重新加载')}
}
onMounted(()=>window.addEventListener('focus',refresh))
onUnmounted(()=>window.removeEventListener('focus',refresh))
function toggle(){
  if(matchMedia('(max-width:800px)').matches) mobile.value=!mobile.value
  else compact.value=!compact.value
}
</script>
<template>
<div class="layout" :class="{compact,mobile}" @keydown.esc="mobile=false">
  <button v-if="mobile" class="shade" aria-label="关闭导航" @click="mobile=false"/>
  <aside>
    <div class="brand"><img src="/favicon.svg" :alt="compact?'海渔通':''"><span>海渔通</span></div>
    <nav aria-label="主菜单">
      <template v-for="(link,i) in links" :key="link.path">
        <small v-if="link.meta.group!==links[i-1]?.meta.group">{{link.meta.group}}</small>
        <RouterLink :to="link.path" :aria-label="link.meta.title" :title="link.meta.title" @click="mobile=false">
          <ElIcon><component :is="link.meta.icon"/></ElIcon><span>{{link.meta.title}}</span>
        </RouterLink>
      </template>
    </nav>
  </aside>
  <div class="work">
    <header>
      <ElButton text :icon="compact?Expand:Fold" aria-label="切换导航" @click="toggle"/>
      <span class="crumb">{{active?.meta.group}} &nbsp; / &nbsp; {{active?.meta.title}}</span>
      <ElButton text class="mail" aria-label="打开消息中心" @click="router.push('/messages')">
        <ElBadge :value="session.unread" :max="99" :hidden="!session.unread"><ElIcon :size="19"><Bell/></ElIcon></ElBadge>
      </ElButton>
      <Profile ref="profile"/>
      <ElButton :icon="SwitchButton" text @click="$emit('logout')">退出</ElButton>
    </header>
    <RouterView v-if="active"  :key="session.user?.id+active.path+'-'+[...session.user?.permissions||[]].sort().join(',')"/>
    <p v-else class="fleet">暂无可访问的页面，请联系管理员。</p>
  </div>
</div>
</template>

