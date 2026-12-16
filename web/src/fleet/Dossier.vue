<script setup lang="ts">
import {computed,ref} from 'vue'
import {ElButton,ElTabs,ElTabPane,ElCollapse,ElCollapseItem} from 'element-plus'
import {useSession} from '../session'
import {actions,type Dossier} from './types'
import Equipment from './Equipment.vue'
const props=defineProps<{record:Dossier;label:(group:string,key:string)=>string}>()
const emit=defineEmits<{action:[kind:string,agent?:string];reload:[]}>()
const auth=useSession(),tab=ref('base')
const ship=computed(()=>props.record.ship)
const can=(key:string)=>props.record.manages&&ship.value.status!=='CANCELLED'&&auth.user?.permissions.includes('fleet:'+key)===true
const current=computed(()=>props.record.voyages.find(v=>!['CLOSED','CANCELLED'].includes(v[4])))
const valid=computed(()=>props.record.zones.some(z=>z[3]==='有效'))
const next=computed(()=>({ACTIVE:'DISABLE',PENDING:'VERIFY',INACTIVE:'REOPEN'} as Record<string,string>)[ship.value.status])
const tables=[
  {key:'crew',label:'船员',cols:['姓名','职务','上船时间','下船时间']},
  {key:'certs',label:'证照',cols:['种类','版本','生效日','到期日','状态','核验时间']},
  {key:'equipment',label:'设备',cols:[]},
  {key:'voyages',label:'航次',cols:['航次号','立项监管港','预计出发','预计返港','状态']},
  {key:'violations',label:'违规',cols:['编号','类型','发生时间','航次号','状态']}
] as const
const states:Record<string,string>={DRAFT:'草稿',PENDING:'待审批',CORRECTION:'待补正',APPROVED:'待出港',AT_SEA:'在海',RETURNED:'待核销',CLOSED:'已结束',CANCELLED:'已取消',VERIFIED:'已核验',REVOKED:'已撤销',WITHDRAWN:'已撤销',ARCHIVED:'已归档'}
</script>
<template>
<div class="dossier">
  <div class="actions">
    <span :class="['fish-status',ship.status]">{{label('VESSEL_STATUS',ship.status)}}</span>
    <ElButton v-if="can('edit')" @click="emit('action','EDIT')">编辑档案</ElButton>
    <ElButton v-if="can('verify')&&next" type="primary" @click="emit('action',next)">{{actions[next]}}</ElButton>
    <ElButton v-if="can('transfer')" @click="emit('action','TRANSFER')">转港</ElButton>
    <ElButton v-if="can('verify')" type="danger" plain @click="emit('action','CANCEL')">注销</ElButton>
  </div>
  <p>最近核验　{{record.verified||'暂无核验记录'}}　 当前航次　
    <RouterLink v-if="current&&auth.user?.permissions.includes('voyage:read')" :to="{path:'/voyages',query:{keyword:current[0]}}">{{current[0]}} · {{states[current[4]]}}</RouterLink>
    <ElButton v-else-if="current" type="primary" link @click="tab='voyages'">{{current[0]}} · {{states[current[4]]||current[4]}}</ElButton>
    <span v-else>暂无可见航次</span>
  </p>
  <ElTabs v-model="tab">
    <ElTabPane label="基本信息" name="base">
      <dl><dt>船东</dt><dd>{{ship.owner}}</dd><dt>船型</dt><dd>{{label('VESSEL_TYPE',ship.type)}}</dd>
        <dt>监管港</dt><dd>{{ship.port}}</dd><dt>船籍港</dt><dd>{{ship.registry}}</dd>
        <dt>船长</dt><dd>{{ship.length.toFixed(2)}} 米</dd><dt>总吨位</dt><dd>{{ship.tonnage.toFixed(2)}}</dd>
        <dt>主机功率</dt><dd>{{ship.power.toFixed(2)}} 千瓦</dd><dt>作业方式</dt><dd>{{label('OPERATION_TYPE',ship.operation)}}</dd>
        <dt>核定渔场</dt><dd>{{ship.ground}}</dd><dt>档案版本</dt><dd>V{{ship.version}}</dd>
      </dl>
      <p>核定作业区　{{record.zones.map(z=>z[1]+' V'+z[2]+' · '+z[3]+(Number(z[4])?' · 离岸上限 '+Number(z[4])+' 米':'')).join('、')||'未配置'}}</p>
      <p v-if="!valid" class="warning">缺少有效边界，作业范围不可自动核验。</p>
      <ElCollapse>
        <ElCollapseItem :title="'档案变更历史（'+record.history.length+'）'">
          <article v-for="h in record.history" :key="h.time">
            <b>{{h.time}}　{{h.port}} · {{label('VESSEL_STATUS',h.status)}}　{{actions[String(h.facts.action).replace('VESSEL_','')]||'初始记录'}}</b>
            <p>{{h.facts.number}} {{h.facts.name}}　{{h.facts.type}}　{{h.facts.owner}}　{{h.facts.registry}}　{{h.facts.operation}} {{h.facts.ground}}</p>
            <p>船长 {{h.facts.lengthM}} 米　总吨位 {{h.facts.tonnage}}　主机功率 {{h.facts.powerKw}} 千瓦　{{String(h.facts.zones||'')}}</p>
            <p v-if="h.facts.reason">原因　{{h.facts.reason}}</p>
          </article>
        </ElCollapseItem>
      </ElCollapse>
      <template v-if="can('delegate')">
        <div class="iam-title"><h3>代办授权</h3><ElButton @click="emit('action','DELEGATE')">新增代办</ElButton></div>
        <p v-for="a in record.delegates" :key="a[0]">{{a[1]}} · {{a[2]}}　{{a[3]}} 至 {{a[4]}}
          <ElButton link type="danger" @click="emit('action','REVOKE',a[0])">撤销代办</ElButton></p>
        <p class="muted" v-if="!record.delegates?.length">暂无有效代办授权</p>
      </template>
    </ElTabPane>
    <ElTabPane v-for="t in tables" :key="t.key" :name="t.key" :label="t.label">
      <Equipment v-if="t.key==='equipment'" :record="record" :editable="can('equipment')" @saved="emit('reload')"/>
      <div v-else class="access-grid">
        <table class="iam-list"><thead><tr><th v-for="c in t.cols" :key="c">{{c}}</th></tr></thead>
          <tbody><tr v-for="(row,i) in record[t.key]" :key="i" :class="{current:t.key==='voyages'&&row===current}">
            <td v-for="(cell,n) in row" :key="n">{{t.cols[n]==='状态'?(t.key==='certs'&&cell==='PENDING'?'待核验':states[cell]||cell):cell}}</td>
          </tr></tbody>
        </table>
        <p v-if="!record[t.key].length" class="muted">暂无{{t.label}}记录</p>
      </div>
    </ElTabPane>
  </ElTabs>
</div>
</template>
<style scoped>
.actions{margin-bottom:12px;display:flex;align-items:center}
.actions span{margin-right:auto}
dl{display:grid;grid-template-columns:90px 1fr 90px 1fr;gap:16px}
dd{margin:0;overflow-wrap:anywhere}
.warning{margin:8px 0 16px;color:#905805}
article{padding:12px;background:#f5f8fb;margin-bottom:8px}
.current{background:#e5f3ff}
.iam-title{margin-top:18px}
</style>
