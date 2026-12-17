<script setup lang="ts">
import {computed,onMounted,ref} from 'vue'
import {ElButton,ElDrawer,ElInput,ElSelect,ElOption,ElDatePicker} from 'element-plus'
import {usePage,time} from './access'
import {useRoute} from 'vue-router'
import {useSession} from '../session'
import Pager from './Pager.vue'
type State=Record<string,unknown>
interface Entry {id:string;actor:string;login:string;failed:boolean;reason:string;action:string;target:string;time:string;request:string;detail:{before?:State;after?:State}}
const auth=useSession()
const login=useRoute().path==='/login-logs'
const canDetail=computed(()=>!login&&auth.user?.permissions.includes('iam:audit:detail'))
const labels:Record<string,string>=login?{LOGIN_OK:'登录成功',LOGIN_FAILED:'登录失败',LOGOUT:'退出登录'}:{
  VESSEL_CREATE:'新增渔船',VESSEL_EDIT:'编辑渔船',VESSEL_VERIFY:'核验入册',VESSEL_DISABLE:'停用渔船',VESSEL_REOPEN:'恢复待核验',
  VESSEL_CANCEL:'注销渔船',VESSEL_TRANSFER:'转港',VESSEL_EXPORT:'导出档案',VESSEL_DELEGATE:'新增代办',VESSEL_REVOKE:'撤销代办',
  EQUIPMENT_CREATE:'登记设备',EQUIPMENT_EDIT:'更新设备',
  WEATHER_PUBLISH:'发布气象预警',WEATHER_SEND:'定向发送预警',WEATHER_RELEASE:'解除预警',
  INCIDENT_REPORT:'应急上报',INCIDENT_RESPOND:'首次响应',INCIDENT_FINISH:'提交处置',INCIDENT_ARCHIVE:'应急归档',INCIDENT_CORRECT:'追加纠错',
  VIOLATION_CREATE:'登记违规',VIOLATION_REVERSE:'撤销违规',PENALTY_PUBLISH:'发布记分类型',PENALTY_END:'设置类型失效',TRACK_REGISTER:'告警转违规',
  RECT_ISSUE:'下发整改',RECT_ACCEPT:'确认整改',RECT_SAVE:'保存整改',RECT_SUBMIT:'提交复查',RECT_RETURN:'退回整改',RECT_CLOSE:'复查销号',
  TRACK_BIND:'启用模拟设备',TRACK_PUBLISH:'发布围栏',TRACK_CLAIM:'认领告警',TRACK_CONFIRM:'确认告警',TRACK_DISMISS:'排除误报',
  VOYAGE_CREATE:'新建航次',VOYAGE_EDIT:'编辑航次',VOYAGE_PRECHECK:'出海预检',VOYAGE_SUBMIT:'提交报备',
  VOYAGE_REQUEST_REVIEW:'申请复核',VOYAGE_RECHECK:'复核重算',VOYAGE_RETURN:'退回报备',VOYAGE_APPROVE:'批准报备',
  VOYAGE_CANCEL:'取消航次',VOYAGE_WITHDRAW:'撤回',VOYAGE_DEPART:'确认出港',VOYAGE_ARRIVE:'回港申报',
  VOYAGE_CLOSE:'核销航次',VOYAGE_REJECT_ARRIVAL:'退回回港申报',
  DOC_UPLOAD:'上传法规',DOC_PUBLISH:'法规自动发布',DOC_RETRY:'重试入库',DOC_DISABLE:'停用法规',DOC_DELETE:'删除法规',
  RULE_DRAFT:'保存规则草稿',RULE_PUBLISH:'发布规则',RULE_DISABLE:'停用规则',RULE_CHECK:'船舶预检',
  LICENSE_ADD:'录入证照',LICENSE_RENEW:'换证登记',LICENSE_VERIFY:'核验证照',LICENSE_REVOKE:'撤销证照',LICENSE_FILE:'下载证照原件',
  CREW_CREATE:'新增船员',CREW_EDIT:'编辑船员',CREW_CERT:'核验船员证照',CREW_FILE:'下载船员凭证',CREW_REVEAL:'查看完整船员信息',
  CREW_BIND:'船员上船',CREW_CLOSE:'船员下船',CREW_EXPORT:'导出船员列表',
  OP_FAILED:'操作失败',SETTING_PUBLISH:'发布参数',NOTICE_CONFIRM:'确认消息',IAM_CREATE:'新增用户',IAM_USER:'编辑用户',IAM_ROLE:'编辑角色',IAM_ROLE_CREATE:'新增角色',IAM_ROLE_DELETE:'删除角色',IAM_RESET:'重置密码',IAM_PASSWORD:'本人改密',IAM_PROFILE:'更新联系方式',
  DICT_CREATE:'新增字典类型',DICT_EDIT:'编辑字典类型',DICT_DELETE:'删除字典类型',
  ITEM_CREATE:'新增字典项',ITEM_EDIT:'编辑字典项',ITEM_DELETE:'删除字典项',
  ORG_CREATE:'新增机构',ORG_EDIT:'编辑机构',ORG_DELETE:'删除机构',
  PORT_CREATE:'新增港口',PORT_EDIT:'编辑港口',PORT_DELETE:'删除港口'}
const columns:Record<string,string>={state:'航次状态',auditId:'审核编号',version:'版本',duty:'职务',vesselId:'渔船 ID',portId:'登记港 ID',start:'上船时间',kind:'证照类别',number:'船号',owner:'船东',registry:'船籍港',type:'船型',port:'监管港',lengthM:'船长',tonnage:'总吨位',powerKw:'主机功率',status:'状态',operation:'作业方式',ground:'渔场',zones:'作业区',agent:'代办账号 ID',end:'截止时间',quantity:'总数',available:'可用数',category:'类别',expires:'检验到期',verifier:'核验人',proof:'设备凭证',key:'参数键',scope:'适用范围',value:'参数值',unit:'单位',effective:'生效时间',revision:'版本',confirmed:'确认状态',parent:'上级机构',portCode:'港口编码',code:'编码',sort:'排序',count:'记录数',uses:'引用数',login:'账号',name:'名称',org:'机构',enabled:'状态',roles:'角色',ports:'管辖港',permissions:'功能权限',changed:'变更字段'}
const {rows,total,page,size,loading,error,load,search,resize}=usePage<Entry>('/access/logs')
const request=ref(''),failed=ref(''),operator=ref(''),action=ref(''),start=ref(''),end=ref('')
const selected=ref<Entry>(),open=ref(false)
const diff=computed(()=>{
  const {before={},after={}}=selected.value?.detail||{}
  return Object.keys(columns).filter(key=>key in before||key in after)
    .map(key=>({label:columns[key],before:display(before[key]),after:display(after[key])}))
    .filter(x=>x.before!==x.after)
})
function display(value:unknown){
  if(typeof value==='boolean')return value?'启用':'停用'
  if(Array.isArray(value))return value.join('、')||'无'
  return String(value??'—')
}
function query(){return search({login:String(login),request:request.value.trim(),failed:failed.value,operator:operator.value.trim(),action:action.value,start:start.value,end:end.value})}
function reset(){request.value=failed.value=operator.value=action.value=start.value=end.value='';return query()}
onMounted(query)
</script>
<template>
  <main class="fleet">
    <div class="iam-title"><h2>{{login?'登录日志':'操作日志'}}</h2><ElButton :loading="loading" @click="load()">刷新</ElButton></div>
    <section class="panel">
      <form class="filters" @submit.prevent="query">
        <ElInput v-model="operator" clearable placeholder="操作人姓名或账号" aria-label="操作人" style="max-width:162px"/>
        <ElSelect v-model="action" clearable placeholder="全部动作" aria-label="筛选动作" style="width:144px">
          <ElOption v-for="(label,key) in labels" :key="key" :value="key" :label="label"/>
        </ElSelect>
        <ElSelect v-if="!login" v-model="failed" clearable placeholder="全部结果" aria-label="筛选结果" style="width:114px">
          <ElOption label="成功" value="false"/><ElOption label="失败" value="true"/>
        </ElSelect>
        <ElInput v-model="request" clearable placeholder="请求编号" aria-label="请求编号" style="max-width:158px"/>
        <ElDatePicker v-model="start" placeholder="开始日期" value-format="YYYY-MM-DD" style="width:144px"/>
        <ElDatePicker v-model="end" placeholder="结束日期" value-format="YYYY-MM-DD" style="width:144px"/>
        <ElButton native-type="submit" type="primary" :loading="loading">查询</ElButton>
        <ElButton @click="reset">重置</ElButton>
      </form>
      <p v-if="error" role="alert">{{error}}</p>
      <div v-else class="access-grid">
        <table class="iam-list log-table">
          <thead><tr><th>时间</th><th>姓名 / 账号</th><th>动作</th><th>{{login?'来源地址':'对象'}}</th><th>结果</th><th>{{login?'请求编号':'操作'}}</th></tr></thead>
          <tbody><tr v-for="l in rows" :key="l.id">
            <td>{{time(l.time)}}</td><td>{{l.actor}}<br><small>{{l.login}}</small></td>
            <td>{{labels[l.action]||l.action}}</td><td>{{l.target}}</td>
            <td><span class="fish-status" :class="l.failed?'PENDING':'ACTIVE'">{{l.failed?l.reason||'失败':'成功'}}</span></td>
            <td><ElButton v-if="canDetail" link type="primary" @click="selected=l;open=true">查看详情</ElButton>
              <span v-else class="request">{{l.request}}</span></td>
          </tr></tbody>
        </table>
        <p v-if="!rows.length">{{loading?'正在加载…':'没有匹配的记录'}}</p>
      </div>
      <Pager v-if="!error" v-bind="{total,page,size,loading}" @page="load" @resize="resize"/>
    </section>
    <ElDrawer v-if="canDetail" v-model="open" title="操作详情" size="min(100%,540px)">
      <template v-if="selected">
        <dl><dt>操作人</dt><dd>{{selected.actor}}</dd><dt>操作时间</dt><dd>{{time(selected.time)}}</dd>
          <dt>动作</dt><dd>{{labels[selected.action]}}</dd><dt>对象</dt><dd>{{selected.target}}</dd>
          <template v-if="selected.reason"><dt>原因</dt><dd>{{selected.reason}}</dd></template>
          <dt>请求编号</dt><dd>{{selected.request}}</dd></dl>
        <p v-if="selected.failed" class="muted">操作未完成，未保存请求正文。</p>
        <p v-else-if="['IAM_RESET','IAM_PASSWORD'].includes(selected.action)" class="muted">仅记录改密操作，不保存密码内容。</p>
        <p v-else-if="selected.action==='IAM_PROFILE'">已更新{{display(selected.detail.after?.changed)}}，不展示联系方式。</p>
        <table v-else-if="diff.length" class="changes">
          <thead><tr><th>字段</th><th>变更前</th><th>变更后</th></tr></thead>
          <tbody><tr v-for="item in diff" :key="item.label"><td>{{item.label}}</td><td>{{item.before}}</td><td>{{item.after}}</td></tr></tbody>
        </table>
        <p v-else class="muted">没有可展示的字段变更。</p>
      </template>
    </ElDrawer>
  </main>
</template>
<style scoped>
.filters{column-gap:8px}
.filters .el-button+.el-button{margin-left:0}
.log-table{min-width:900px}
.log-table td:first-child{white-space:nowrap}
.log-table small,.request{font-size:12px;color:var(--fish-muted)}
.request{white-space:normal;overflow-wrap:anywhere;display:block;max-width:180px;user-select:all}

.changes{border-collapse:collapse;table-layout:fixed;width:100%;text-align:left}
.changes th,.changes td{padding:10px;border-bottom:1px solid var(--fish-line);overflow-wrap:anywhere}
.changes th{background:#f1f5fa}
.changes td:last-child{color:var(--fish-action)}
</style>
