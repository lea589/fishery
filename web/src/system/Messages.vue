<script setup lang="ts">
import {inject,onMounted,ref} from 'vue'
import {useRouter} from 'vue-router'
import {ElButton,ElSelect,ElOption,ElDatePicker,ElDrawer,ElPagination,ElMessage,ElTag} from 'element-plus'
import {Refresh} from '@element-plus/icons-vue'
import {useSession} from '../session'
import {time,usePage} from './access'

const labels={ACCOUNT:'账号通知',ACCESS:'授权变更',SETTING:'参数发布',LICENSE:'证照到期',VOYAGE:'航次进度',TRACKING:'船位告警',WEATHER:'气象通知',INCIDENT:'应急工单',ENFORCEMENT:'违规与整改'}
interface Item {
  id:string;created:string;readAt:string|null;confirmedAt:string|null;canOpen:boolean
  body:{type:keyof typeof labels;title:string;text:string;key:string;scope:string}
}
const auth=useSession(),router=useRouter(),showProfile=inject<()=>void>('showProfile')
const path='/access/notices'
const {rows,total,page,size,error,loading,load,search}=usePage<Item,{unread:number}>(path,data=>auth.unread=data.unread)
const unread=ref(''),type=ref(''),start=ref(''),end=ref('')
const selected=ref<Item>(),open=ref(false),busy=ref(false)
function query(){return search({unread:unread.value,type:type.value,start:start.value,end:end.value})}
function reset(){unread.value=type.value=start.value=end.value='';query()}
async function inspect(item:Item){
  if(busy.value)return
  busy.value=true
  try{
    if(!item.readAt){
      await auth.api(path+'/'+item.id+'/read',{})
      await load()
    }
    selected.value=item
    open.value=true
  }catch(e){ElMessage.error((e as Error).message)}
  finally{busy.value=false}
}
async function confirm(item:Item){
  if(busy.value)return
  busy.value=true
  try{
    await auth.api(path+'/'+item.id+'/confirm',{})
    open.value=false
    ElMessage.success('已确认知悉')
    await load()
  }catch(e){ElMessage.error((e as Error).message)}
  finally{busy.value=false}
}
function details(item:Item){
  open.value=false
  const {type,key,scope}=item.body
  if(type==='ENFORCEMENT')router.push({path:'/enforcement',query:{[scope]:key}})
  else if(type==='INCIDENT')router.push({path:'/emergency',query:{incident:key}})
  else if(type==='TRACKING')router.push({path:'/tracking',query:{id:key}})
  else if(type==='VOYAGE')router.push({path:'/voyages',query:{id:key}})
  else if(type==='LICENSE')router.push({path:'/licenses',query:{focus:key}})
  else if(type==='SETTING')router.push({path:'/settings',query:{key,scope}})
  else showProfile?.()
}
onMounted(async()=>{
  try{size.value=(await auth.summary()).size;await load()}
  catch(e){error.value=(e as Error).message}
})
</script>
<template>
  <main class="fleet">
    <div class="iam-title"><h2>消息中心 <small>{{auth.unread}} 条未读</small></h2>
      <ElButton :loading="loading" :icon="Refresh" @click="load()">刷新</ElButton>
    </div>
    <section class="panel">
      <form class="filters" @submit.prevent="query">
        <ElSelect v-model="unread" clearable placeholder="全部状态" aria-label="阅读状态">
          <ElOption label="未读" value="true"/><ElOption label="已读" value="false"/>
        </ElSelect>
        <ElSelect v-model="type" clearable placeholder="全部类型" aria-label="消息类型">
          <ElOption v-for="(name,key) in labels" :key="key" :label="name" :value="key"/>
        </ElSelect>
        <ElDatePicker v-model="start" placeholder="开始日期" value-format="YYYY-MM-DD" style="width:150px"/>
        <ElDatePicker v-model="end" placeholder="结束日期" value-format="YYYY-MM-DD" style="width:150px"/>
        <ElButton native-type="submit" type="primary" :loading="loading">查询</ElButton>
        <ElButton @click="reset">重置</ElButton>
      </form>
      <p v-if="error" role="alert">{{error}}</p>
      <div v-else class="access-grid">
        <table class="iam-list">
          <thead><tr><th>状态</th><th>消息类型</th><th>标题</th><th>接收时间</th><th>业务确认</th></tr></thead>
          <tbody><tr v-for="item in rows" :key="item.id">
            <td><ElTag :type="item.readAt?'info':'primary'">{{item.readAt?'已读':'未读'}}</ElTag></td>
            <td>{{labels[item.body.type]}}</td>
            <td><ElButton link type="primary" :disabled="busy" @click="inspect(item)">{{item.body.title}}</ElButton></td>
            <td>{{time(item.created)}}</td>
            <td>{{['ACCESS','WEATHER'].includes(item.body.type)?(item.confirmedAt?'已确认':'待确认'):'无需确认'}}</td>
          </tr></tbody>
        </table>
        <p v-if="!rows.length" class="muted">{{loading?'正在加载…':'暂无符合条件的消息'}}</p>
      </div>
      <footer v-if="total" class="iam-pager">
        <span>共 {{total}} 条</span>
        <ElPagination size="small" background :disabled="loading" :total="total" :current-page="page" :page-size="size"
          layout="prev, pager, next" @update:current-page="load"/>
      </footer>
    </section>
    <ElDrawer v-model="open" title="消息详情" size="480px">
      <template v-if="selected">
        <h3>{{selected.body.title}}</h3>
        <small>{{labels[selected.body.type]}} · {{time(selected.created)}}</small>
        <p>{{selected.body.text}}</p>
        <p v-if="selected.confirmedAt">已于 {{time(selected.confirmedAt)}} 确认知悉</p>
        <ElButton v-if="selected.canOpen" @click="details(selected)">{{selected.body.type==='ENFORCEMENT'?'查看记录':selected.body.type==='INCIDENT'?'查看工单':selected.body.type==='TRACKING'?'查看船位':selected.body.type==='VOYAGE'?'查看航次':selected.body.type==='LICENSE'?'查看证照':selected.body.type==='SETTING'?'查看参数版本':'查看个人中心'}}</ElButton>
        <span v-else-if="selected.body.type!=='WEATHER'" class="muted">当前无权查看关联详情</span>
        <ElButton v-if="['ACCESS','WEATHER'].includes(selected.body.type)&&!selected.confirmedAt" type="primary" :loading="busy" @click="confirm(selected)">确认知悉</ElButton>
      </template>
    </ElDrawer>
  </main>
</template>
<style scoped>
small{font-size:14px;font-weight:400;color:var(--fish-muted)}
p{line-height:1.8}
</style>
