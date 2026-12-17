<script setup lang="ts">
import {ref,computed,onMounted} from 'vue'
import {ElButton,ElSelect,ElOption,ElDrawer,ElDatePicker,ElTag} from 'element-plus'
import {useSession} from '../session'
import {type Options,type Receipt,labels,tone,dateTime} from './types'
const props=defineProps<{ships:Options['ships']}>()
defineEmits<{close:[]}>()
// Default to one hour from now in Beijing (UTC+8).
const auth=useSession(),vessel=ref(props.ships[0]?.id),departure=ref(new Date(Date.now()+9*3600000).toISOString().slice(0,19))
const busy=ref(false),error=ref(''),records=ref<Receipt[]>([]),id=ref<number>(),compare=ref<number>(),selected=ref('')
const snapshot=computed(()=>records.value.find(r=>r.id===id.value)?.snapshot)
const previous=computed(()=>records.value.find(r=>r.id===compare.value)?.snapshot)
const rank:Record<string,number>={ERROR:0,HIT:1,PASS:2,SKIP:3}
const hits=computed(()=>[...snapshot.value?.report.hits||[]].sort((a,b)=>rank[a.outcome]-rank[b.outcome]))
const current=computed(()=>hits.value.find(h=>h.rule.code===selected.value)||hits.value[0])
const prior=(code:string)=>previous.value?.report.hits.find(h=>h.rule.code===code)
const removed=computed(()=>previous.value?.report.hits.filter(h=>!hits.value.some(x=>x.rule.code===h.rule.code)))
const links:Record<string,[string,string]>={'记分流水':['enforcement:read','/enforcement'],'整改任务':['enforcement:read','/enforcement'],'证照台账':['license:read','/licenses'],'船员管理':['crew:read','/crew'],'渔船档案':['fleet:read','/fleet']}
const target=computed(()=>{
  const entry=current.value?.rule.conditions.entry
  const link=entry&&links[entry]
  if(!link||!auth.user?.permissions.includes(link[0])||!vessel.value)return null
  if(link[1]==='/enforcement')return {path:link[1],query:{vessel:String(vessel.value),tab:entry==='整改任务'?'tasks':'score'}}
  if(link[1]==='/crew')return {path:link[1],query:{vessel:String(vessel.value)}}
  if(link[1]==='/fleet')return {path:link[1],query:{keyword:snapshot.value?.ship.split(' · ')[0]}}
  const term=current.value?.rule.conditions.terms.find(t=>['inspection','registration','fishing'].includes(t.field))
  return {path:link[1],query:term?{subject:'V'+vessel.value,kind:term.field.toUpperCase()}:{kind:current.value?.rule.conditions.terms.some(t=>t.field==='uninsured')?'INSURANCE':''}}
})
function select(){
  selected.value=''
  if(compare.value===id.value)compare.value=undefined
}
async function load(run=false){
  if(!vessel.value||busy.value)return
  busy.value=true;error.value='';selected.value='';compare.value=undefined;id.value=undefined
  try{
    if(run){
      const item=await auth.api<Receipt>('/rules/preview',{vessel:vessel.value,departure:departure.value})
      records.value=[item,...records.value].slice(0,30)
    }else records.value=await auth.api<Receipt[]>('/rules/history/'+vessel.value)
    id.value=records.value[0]?.id
  }catch(e){error.value='未完成核验 · '+(e as Error).message;records.value=[]}
  finally{busy.value=false}
}
onMounted(()=>load())
</script>
<template>
<ElDrawer :model-value="true" title="船舶预检 · 教学模拟" size="min(1040px, 90vw)" @closed="$emit('close')">
  <div class="controls">
    <ElSelect v-model="vessel" filterable :disabled="busy" placeholder="选择管辖船舶" style="width:330px" @change="load()">
      <ElOption v-for="s in ships" :key="s.id" :value="s.id" :label="s.name"/>
    </ElSelect>
    预计出港<ElDatePicker v-model="departure" :disabled="busy" type="datetime" value-format="YYYY-MM-DDTHH:mm:ss" :clearable="false"/>
    <ElButton type="primary" :loading="busy" :disabled="!vessel||!departure" @click="load(true)">执行预检</ElButton>
  </div>
  <p class="explain">按预计出港时的在船任职和已登记资料核验。独立预检不创建航次，结果仅供教学使用。</p>
  <p v-if="busy">正在读取资料…</p><p v-else-if="error" role="alert">{{error}}</p>
  <p v-else-if="!ships.length">当前管辖范围内没有船舶。</p>
  <p v-else-if="!snapshot">暂无预检记录，请确认预计出港时间后执行预检。</p>
  <template v-else>
    <div class="controls">
      历史记录<ElSelect v-model="id" style="width:300px" @change="select">
        <ElOption v-for="r in records" :key="r.id" :value="r.id" :label="'#'+r.id+' · '+dateTime(r.snapshot.checked)+' · '+labels[r.snapshot.report.decision]"/>
      </ElSelect>
      对比<ElSelect v-model="compare" clearable style="width:300px" placeholder="选择另一条记录">
        <ElOption v-for="r in records.filter(r=>r.id!==id)" :key="r.id" :value="r.id" :label="'#'+r.id+' · '+dateTime(r.snapshot.checked)+' · '+labels[r.snapshot.report.decision]"/>
      </ElSelect>
    </div>
    <div class="summary"><strong>{{snapshot.ship}} · 预检 #{{id}}</strong>
      <ElTag :type="tone(snapshot.report.decision)">{{labels[snapshot.report.decision]}}</ElTag>
      <span>预计出港 {{dateTime(snapshot.departure)}}</span><span>核验 {{dateTime(snapshot.checked)}}</span>
    </div>
    <p v-if="snapshot.report.decision==='ERROR'" role="alert">未完成核验，禁止流转。请监管员核对资料来源及适用规则。</p>
    <p v-if="removed?.length">仅对比记录包含 {{removed.map(h=>h.rule.code).join('、')}}</p>
    <div class="columns" v-if="current">
      <div class="items">
        <button v-for="h in hits" :key="h.rule.id" :class="{active:h===current}" @click="selected=h.rule.code">
          <ElTag :type="tone(h.outcome==='HIT'?h.rule.decision:'')">{{h.outcome==='HIT'?labels[h.rule.decision]:labels[h.outcome]}}</ElTag>
          {{h.rule.code}}　{{h.rule.name}}
          <small v-if="previous">对比记录 {{prior(h.rule.code)?'V'+prior(h.rule.code)!.rule.revision+' · '+labels[prior(h.rule.code)!.outcome]:'未包含'}}</small>
        </button>
      </div>
      <article>
        <strong>{{current.rule.code}} · V{{current.rule.revision}}　{{current.rule.name}}</strong>
        <h4>实测值与命中条件 · {{current.rule.conditions.logic==='ALL'?'全部满足':'任一满足'}}</h4>
        <p v-for="line in current.evidence" :key="line">{{line}}</p>
        <template v-if="previous"><h4>对比记录 #{{compare}}</h4><p>{{prior(current.rule.code)?.evidence.join('；')||'未包含此规则'}}</p></template>
        <h4>{{current.rule.clause}}</h4><p>{{current.rule.content}}</p>
        <template v-if="current.outcome==='HIT'">
          <h4>整改建议</h4><p>{{current.rule.guidance}}</p>
          <RouterLink v-if="target" :to="target">前往{{current.rule.conditions.entry}} →</RouterLink>
          <p v-else>关联资料 · {{current.rule.conditions.entry}}（见下方快照）</p>
        </template>
        <details :key="id+'-'+current.rule.id" :open="current.outcome==='HIT'&&['uninsured','unfit','tasks','points','weather'].some(f=>current?.rule.conditions.terms.some(t=>t.field===f))"><summary>资料快照 · 船舶 V{{snapshot.version}} · 规则集 {{snapshot.ruleSet.slice(0,12)}}</summary>
          <p v-for="(s,i) in snapshot.facts.sources" :key="i">
            <RouterLink v-if="s.startsWith('气象事件 #')&&auth.user?.permissions.includes('emergency:manage')" :to="{path:'/emergency',query:{weather:s.split('#')[1].split(' ')[0]}}">{{s}} →</RouterLink>
            <template v-else>{{s}}</template>
          </p>
          <p v-if="!snapshot.facts.sources.length">未查到关联资料</p>
        </details>
      </article>
    </div>
  </template>
</ElDrawer>
</template>
<style scoped>
.controls,.summary{display:flex;gap:12px;align-items:center;flex-wrap:wrap}
.summary{background:#edf5fc;padding:15px;margin:16px 0;border-radius:7px}
.explain{margin:14px 0 18px}
.summary span,.explain,small{font-size:13px;color:#50667d}
small{display:block;margin-top:6px}
.columns{display:grid;grid-template-columns:38% 1fr;gap:18px}
.items,article{border:1px solid #dbe5ee;border-radius:8px;overflow:hidden}
.items button{display:block;width:100%;border:none;border-bottom:1px solid #edf1f5;padding:13px;text-align:left;background:white;color:#24425b;font:inherit;cursor:pointer}
.items button.active,.items button:hover{background:#eef6ff;box-shadow:inset 3px 0 #2365bd}
.items .el-tag{margin-right:8px;min-width:64px}
article{padding:20px;line-height:1.65;overflow-wrap:anywhere}
h4{margin:18px 0 4px;color:#495f76;font-size:13px}
article p{margin:4px 0}
details{margin-top:18px;padding-top:12px;border-top:1px solid #e3eaf2}
summary,a{cursor:pointer;color:#1558a9}
[role=alert]{color:#ab2932}
</style>
