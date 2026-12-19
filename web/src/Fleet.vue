<script setup lang="ts">
import {useRoute} from 'vue-router'
import {ref,onMounted,computed} from 'vue'
import {ElButton,ElDrawer,ElInput,ElSelect,ElOption,ElTable,ElTableColumn,ElPagination,ElMessage} from 'element-plus'
import {Search} from '@element-plus/icons-vue'
import {useFleetDictionary} from './fleetDictionary'
import {useSession} from './session'
interface VesselRow{
  id:string;number:string;name:string;port:string;operation:string;status:string;tonnage:number
}
import ArchiveForm from './fleet/ArchiveForm.vue'
import ShipDossier from './fleet/Dossier.vue'
import {download,type Dossier,type Choice} from './fleet/types'
const form=ref<InstanceType<typeof ArchiveForm>>()
const ports=ref<Choice[]>([]),port=ref(''),exporting=ref(false)
const session=useSession()
const canDetail=computed(()=>session.user?.permissions.includes('fleet:detail'))
const {loadOptions,problem,label,statuses,types,operations}=useFleetDictionary()
const type=ref(''),operation=ref('')
const route=useRoute()
const keyword=ref(String(route.query.keyword||'')),status=ref(String(route.query.status||'')),page=ref(1),total=ref(0)
const rows=ref<VesselRow[]>([]),selected=ref<Dossier>(),opened=ref(false),loading=ref(false),error=ref('')
const pageSize=ref(8)
let seq=0,detailSeq=0
let filters={port:'',keyword:'',status:'',type:'',operation:''}
async function fetchPage(p:number):Promise<void>{
  const current=++seq
  loading.value=true;error.value=''
  try{
    const params=new URLSearchParams({...filters,page:String(p)})
    const data=await session.api<{items:VesselRow[],total:number,size:number}>('/vessels?'+params)
    if(current===seq&&p>1&&!data.items.length)return fetchPage(Math.max(1,Math.ceil(data.total/data.size)))
    if(current===seq){pageSize.value=data.size;rows.value=data.items;total.value=data.total;page.value=p}
  }catch(e){if(current===seq){error.value=(e as Error).message;rows.value=[];total.value=0}}
  finally{if(current===seq)loading.value=false}
}
function search(){
  filters={port:port.value,keyword:keyword.value.trim(),status:status.value||'',type:type.value||'',operation:operation.value||''}
  fetchPage(1)
}
async function detail(vesselId:string){
  const id=++detailSeq
  try{
    const data=await session.api<Dossier>('/vessels/'+vesselId+'/dossier')
    if(id===detailSeq){selected.value=data;opened.value=true}
  }catch(e){if(id===detailSeq){opened.value=false;selected.value=undefined;ElMessage.error((e as Error).message)}}
}
async function loadPorts(){
  try{ports.value=await session.api<Choice[]>('/vessels/ports')}
  catch(e){ElMessage.error((e as Error).message)}
}
async function saved(id:string,transfer:boolean){
  if(transfer){opened.value=false;detailSeq++}
  else if(opened.value)await detail(id)
  await Promise.all([loadPorts(),fetchPage(page.value)])
}
async function exportList(){
  exporting.value=true
  try{
    const csv=await session.api<string>('/vessels/export',filters)
    download('渔船档案.csv',new Blob([String.fromCharCode(65279),csv],{type:'text/csv;charset=utf-8'}))
  }catch(e){ElMessage.error((e as Error).message)}
  finally{exporting.value=false}
}
onMounted(()=>{loadOptions();loadPorts();search()})
</script>
<template>
<main class="fleet">
  <div class="iam-title"><h2>渔船档案</h2>
    <div>
      <ElButton v-if="canDetail&&session.user?.permissions.includes('fleet:export')" :loading="exporting" :disabled="loading||!!error" @click="exportList">导出查询结果</ElButton>
      <ElButton v-if="canDetail&&session.user?.permissions.includes('fleet:create')" type="primary" @click="form?.show('CREATE')">新增渔船</ElButton>
    </div>
  </div>

  <section class="panel">
    <p v-if="problem" role="alert">字典加载失败，暂时显示原始值。<ElButton link @click="loadOptions">重试</ElButton></p>
    <form class="filters" @submit.prevent="search">
      <ElInput style="max-width:210px" v-model="keyword" aria-label="搜索船舶" :prefix-icon="Search" maxlength="100" clearable placeholder="船名、船号或监管港"/>
      <ElSelect v-model="port" clearable value-on-clear="" placeholder="全部监管港" aria-label="监管港">
        <ElOption v-for="p in ports" :key="p.id" :label="p.name+' · '+p.code" :value="p.id"/>
      </ElSelect>
      <ElSelect v-model="status" clearable value-on-clear="" placeholder="全部状态" aria-label="状态">
        <ElOption v-for="o in statuses" :key="o.code" :label="o.name+(o.enabled?'':'（已停用）')" :value="o.code"/>
      </ElSelect>
      <ElSelect v-model="type" clearable value-on-clear="" placeholder="全部船型" aria-label="船型">
        <ElOption v-for="o in types" :key="o.code" :label="o.name+(o.enabled?'':'（已停用）')" :value="o.code"/>
      </ElSelect>
      <ElSelect v-model="operation" clearable value-on-clear="" placeholder="全部作业方式" aria-label="作业方式">
        <ElOption v-for="o in operations" :key="o.code" :label="o.name+(o.enabled?'':'（已停用）')" :value="o.code"/>
      </ElSelect>
      <ElButton type="primary" :loading="loading" native-type="submit">查询</ElButton>
      <ElButton @click="keyword='';port='';status='';type='';operation='';search()">重置</ElButton>
    </form>
    <p v-if="error" role="alert">{{error}} <ElButton @click="search">重试</ElButton></p>
    <div v-else>
    <div class="mobile-list">
      <p v-if="!rows.length">{{loading?'加载中…':'没有匹配的档案'}}</p>
      <article v-for="row in rows" :key="row.id">
        <div><strong>{{row.number}} · {{row.name}}</strong><span class="fish-status" :class="row.status">{{label('VESSEL_STATUS',row.status)}}</span></div>
        <div><span>{{row.port}} · {{label('OPERATION_TYPE',row.operation)}} · 总吨位 {{row.tonnage}}</span><ElButton v-if="canDetail" link type="primary" @click="detail(row.id)">详情</ElButton></div>
      </article>
    </div>
    <ElTable :data="rows" :empty-text="loading?'加载中…':'没有匹配的档案'" :aria-busy="loading">
      <ElTableColumn prop="number" label="船号" min-width="125" fixed/>
      <ElTableColumn prop="name" label="船名" min-width="96"/>
      <ElTableColumn prop="port" label="监管港" min-width="90"/>
      <ElTableColumn label="作业方式" min-width="95">
        <template #default="{row}">{{label('OPERATION_TYPE',row.operation)}}</template>
      </ElTableColumn>
      <ElTableColumn prop="tonnage" label="总吨位" min-width="85"/>
      <ElTableColumn label="档案状态" min-width="100">
        <template #default="{row}"><span class="fish-status" :class="row.status">{{label('VESSEL_STATUS',row.status)}}</span></template>
      </ElTableColumn>
      <ElTableColumn v-if="canDetail" label="操作" width="84" fixed="right">
        <template #default="{row}"><ElButton v-if="canDetail" link type="primary" @click="detail(row.id)">详情</ElButton></template>
      </ElTableColumn>
    </ElTable>
    </div>
    <footer v-if="!error"><span>{{loading?'查询中…':'共 '+total+' 艘'}}</span>
      <ElPagination size="small" :pager-count="5" layout="prev,pager,next" :page-size="pageSize" :total="total" :current-page="page" @current-change="fetchPage"/>
    </footer>
  </section>
  <ElDrawer v-if="canDetail" v-model="opened" destroy-on-close :title="selected?.ship.number+' · '+selected?.ship.name" size="820px" @close="detailSeq++">
    <ShipDossier v-if="selected" :key="selected.ship.id" :record="selected" :label="label" @reload="detail(selected.ship.id)" @action="(kind,agent)=>form?.show(kind,selected,agent)"/>
  </ElDrawer>
  <ArchiveForm ref="form" @saved="saved"/>
</main>
</template>
