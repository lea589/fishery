<script setup lang="ts">
import {ref,onMounted,computed} from 'vue'
import {useFleetDictionary} from './fleetDictionary'
import {useSession} from './session'
import {ElButton} from 'element-plus'
const auth=useSession()
const {label,loadOptions,problem,statuses}=useFleetDictionary()
const totals=ref(new Map<string,number>())
const pending=ref<{name:string;number:string;port:string}[]>([])
const categories=computed(()=>{
  const configured=statuses.value.filter(o=>o.enabled||totals.value.has(o.code)).map(o=>o.code)
  return [...new Set(['',...configured,...totals.value.keys()])]
})
const error=ref(false),ready=ref(false)
async function load(){
  error.value=false
  ready.value=false
  try{
    const data=await auth.api<{counts:{status:string;count:number}[];pending:typeof pending.value}>('/vessels/overview')
    totals.value=new Map(data.counts.map(r=>[r.status,r.count]))
    totals.value.set('',data.counts.reduce((sum,r)=>sum+r.count,0))
    pending.value=data.pending
    ready.value=true
  }catch{error.value=true}
}
onMounted(()=>{loadOptions();load()})
</script>
<template>
<main class="fleet">
  <h2>档案概览</h2><p class="muted">当前账号可查阅的渔船档案，按登记状态统计</p>
  <p v-if="problem" role="alert">状态名称加载失败。<ElButton link @click="loadOptions">重试</ElButton></p>
  <p v-if="error" role="alert">无法获取档案 <ElButton @click="load">重新加载</ElButton></p>
  <template v-else>
    <section class="metrics" style="grid-template-columns:repeat(auto-fit,minmax(172px,1fr))">
      <RouterLink v-for="status in categories" :key="status" :to="{path:'/fleet',query:{status}}">
        {{status?label('VESSEL_STATUS',status):'全部档案'}}<strong>{{ready?(totals.get(status)??0):'—'}} <small>艘</small></strong>
      </RouterLink>
    </section>
    <section class="panel">
      <h3>待核验档案</h3>
      <p class="muted">按档案编号显示前 5 艘</p>
      <p v-if="ready&&!pending.length">当前没有待核验的渔船</p>
      <RouterLink v-for="v in pending" :key="v.number" class="pending-row" :to="{path:'/fleet',query:{keyword:v.number}}">
        <b>{{v.number}}　{{v.name}}</b><span>{{v.port}}　查看档案 →</span>
      </RouterLink>
    </section>
  </template>
</main>
</template>
