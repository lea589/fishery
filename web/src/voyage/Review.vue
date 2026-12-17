<script setup lang="ts">
import {computed,ref} from 'vue'
import {ElSelect,ElOption,ElTag} from 'element-plus'
import {states,actions,time,type Detail,type Options} from './types'
import {labels,tone} from '../compliance/types'
import {useSession} from '../session'
const auth=useSession()
const props=defineProps<{detail:Detail;options:Options}>()
const d=props.detail,t=d.trip
const port=(id:number)=>props.options.ports.find(p=>p.id===id)?.name||'—'
const selected=ref(d.audits[0]?.id)
const audit=computed(()=>d.audits.find(a=>a.id===selected.value))
const snapshot=computed(()=>audit.value?.facts.snapshot)
const hits=computed(()=>[...snapshot.value?.report.hits||[]].sort((a,b)=>Number(b.outcome==='HIT')-Number(a.outcome==='HIT')))
const old=computed(()=>d.forms.find(x=>x.revision===audit.value?.facts.revision)?.form||audit.value?.facts.manifest)
const historical=ref(false)
const plan=computed(()=>historical.value&&old.value?old.value.plan:t.plan)
const members=computed(()=>historical.value&&old.value?old.value.members:d.members)
function select(id:number){selected.value=id;historical.value=!!old.value}
</script>
<template>
  <div class="strip">
    <strong>{{states[t.state]}}</strong>
    <ElTag v-if="t.status==='REVIEW'" type="warning">等待人工复核</ElTag>
    <span>监管港　{{port(t.port)}}</span><span>{{t.revision?'第 '+t.revision+' 次申报':'尚未提交'}}</span>
    <span>实际出港　{{time(t.departed)}}</span><span v-if="t.arrived">实际回港　{{port(t.actualPort)}} · {{time(t.arrived)}}</span>
  </div>
  <div class="notice" v-if="d.arrival">
    <b>回港核对</b>　{{d.arrival.points}} 个轨迹点 · {{d.arrival.track}} · 未结告警 {{d.arrival.alerts}} 条
    <p v-if="d.arrival.exceptions.length">{{d.arrival.exceptions.join('；')}}。{{t.state==='RETURNED'?'核销需人工说明。':''}}</p>
  </div>
  <div class="columns">
    <div>
      <section>
        <h3>{{historical&&old?(audit?.facts.revision?'申请快照 · 第 '+audit.facts.revision+' 次':'预检快照'):'当前报备计划'}}
          <button v-if="old" @click="historical=!historical">{{historical?'看当前计划':'看申请快照'}}</button>
        </h3>
        <dl>
          <dt>出发港</dt><dd>{{port(plan.departPort)}}</dd>
          <dt>计划回港</dt><dd>{{port(plan.returnPort)}}</dd>
          <dt>计划出港</dt><dd>{{time(plan.start)}}</dd>
          <dt>计划返港</dt><dd>{{time(plan.end)}}</dd>
          <dt>作业区</dt><dd>{{plan.zone}}</dd>
          <dt>作业类型</dt><dd>{{plan.operation}}</dd>
          <dt>联系人</dt><dd>{{plan.contact}}</dd>
          <dt>{{t.departed&&!historical?'冻结名单':'出航名单'}}</dt><dd>{{members.length}} 人</dd>
        </dl>
        <div class="people"><span v-for="m in members" :key="m.id">{{m.name}} · {{m.duty}}</span></div>
        <p v-if="plan.crew.length!==members.length" class="warn">部分任职已变化，请核对名单。</p>
      </section>
      <section>
        <h3>办理记录</h3>
        <div class="event" v-for="(e,i) in d.events" :key="i">
          <b>{{actions[e.action]}} · {{states[e.after]}}</b>
          <button v-if="e.auditId" @click="select(e.auditId)">核验 #{{e.auditId}}</button>
          <small>{{time(e.time)}}　{{e.actor}}</small>
          <p v-if="e.reason">{{e.reason}}</p>
        </div>
      </section>
    </div>
    <section>
      <h3>核验记录 <small>教学模拟 · 以服务端重算为准</small></h3>
      <template v-if="audit&&snapshot">
        <ElSelect v-model="selected" @change="select">
          <ElOption v-for="a in d.audits" :key="a.id" :value="a.id" :label="'#'+a.id+' · '+actions[a.stage]+' · '+time(a.facts.snapshot.checked)+' · '+labels[a.facts.snapshot.report.decision]"/>
        </ElSelect>
        <p v-if="audit.facts.consistent===false" class="warn">船舶、作业区或申报任职已发生变化，请补正后重新提交。</p>
        <div class="result"><ElTag :type="tone(snapshot.report.decision)">{{labels[snapshot.report.decision]}}</ElTag>
          <span>命中 {{hits.filter(h=>h.outcome==='HIT').length}} / {{hits.length}} 项</span>
          <small>规则集 {{snapshot.ruleSet.slice(0,12)}}</small>
        </div>
        <p>核验出港时间　{{time(snapshot.departure)}}　{{audit.id===d.audits[0]?.id?'最近一次':'历史快照'}}</p>
        <details v-for="h in hits" :key="audit.id+'-'+h.rule.id" :open="h.outcome==='HIT'">
          <summary>{{h.rule.code}} · V{{h.rule.revision}}　{{h.rule.name}}
            <ElTag :type="tone(h.outcome==='HIT'?h.rule.decision:'')" size="small">{{h.outcome==='HIT'?labels[h.rule.decision]:labels[h.outcome]}}</ElTag></summary>
          <p v-for="line in h.evidence" :key="line">{{line}}</p>
          <small>{{h.rule.clause}}　{{h.rule.content}}</small>
          <p v-if="h.outcome==='HIT'" class="warn">{{h.rule.conditions.entry}} · {{h.rule.guidance}}</p>
        </details>
        <details :key="audit.id"><summary>查看当时的资料来源</summary>
          <p v-for="(s,i) in snapshot.facts.sources" :key="i">
            <RouterLink v-if="s.startsWith('气象事件 #')&&auth.user?.permissions.includes('emergency:manage')" :to="{path:'/emergency',query:{weather:s.split('#')[1].split(' ')[0]}}">{{s}} →</RouterLink>
            <template v-else>{{s}}</template>
          </p>
        </details>
      </template>
      <p v-else>尚未核验。选择本次出航人员后可预检，正式提交时将重新核验。</p>
    </section>
  </div>
</template>
<style scoped>
.strip,.result,.people{display:flex;align-items:center;gap:12px;flex-wrap:wrap}
.strip{background:#eef5fd;border-radius:8px;padding:16px;margin-bottom:14px;gap:20px}
.strip strong{font-size:17px;color:#154a82}
.columns{display:grid;grid-template-columns:minmax(330px,39%) minmax(0,1fr);gap:16px;align-items:start}
section{border:1px solid #dce6ef;border-radius:8px;margin-bottom:14px;padding:16px;overflow-wrap:anywhere}
h3{font-size:16px;margin:0 0 16px;display:flex;justify-content:space-between;align-items:center}
dl{display:grid;grid-template-columns:84px 1fr;row-gap:11px}
dt,small{color:#51687d}
dd{margin:0}
.people{gap:6px}
.people span{background:#f0f5f9;border-radius:4px;padding:5px 8px}
small{display:block;font-size:13px;line-height:1.6;font-weight:400}
.event{padding:0 0 16px 13px;border-left:2px solid #d9e8f7;position:relative}
.event:before{content:'';width:8px;height:8px;position:absolute;left:-5px;top:5px;border-radius:50%;background:#3775b9}
.event small{margin-top:3px}
button{float:right;background:none;border:0;color:#1558a9;cursor:pointer}
.result{margin:14px 0}
details{border-top:1px solid #e1e9f0;padding:13px 0;line-height:1.6}
summary{font-weight:600;cursor:pointer}
summary .el-tag{float:right}
p{margin:7px 0;line-height:1.7}
.notice,.warn{color:#8c490a;background:#fff7e8;padding:10px;border-radius:6px}
.notice{margin-bottom:14px}
</style>
