import assert from 'node:assert/strict'
import {setTimeout as sleep} from 'node:timers/promises'

const base='http://127.0.0.1:18080/api/v1'
const password=process.env.FISH_ACCEPT_PASSWORD
assert(password,'需要隔离验收账号密码')
async function login(user){
  let cookie='',csrf=''
  async function request(path,body,expected=200,key=crypto.randomUUID()){
    const form=body instanceof URLSearchParams
    const response=await fetch(base+path,{
      method:body?'POST':'GET',redirect:'error',signal:AbortSignal.timeout(30000),
      headers:{cookie,'X-CSRF-TOKEN':csrf,'Idempotency-Key':key,
        'Content-Type':form?'application/x-www-form-urlencoded':'application/json'},
      body:form?body:JSON.stringify(body)
    })
    for(const item of response.headers.getSetCookie())if(item.startsWith('FISHERY_SESSION='))cookie=item.split(';')[0]
    if(response.ok&&path==='/chat/stream')return response.text()
    if(response.ok&&path.endsWith('/file'))return new Uint8Array(await response.arrayBuffer())
    const data=await response.json()
    if(expected==='status')return response.status
    assert.equal(response.status,expected,user+' '+path+' '+data.message)
    return data.data
  }
  csrf=(await request('/csrf')).token
  await request('/sessions',new URLSearchParams({username:'demo_'+user,password}))
  csrf=(await request('/csrf')).token
  assert.equal((await request('/me')).login,'demo_'+user)
  return request
}
const staff=await login('staff'),owner=await login('owner'),west=await login('west')
const local=(seconds=0)=>new Date(Date.now()+28800000+seconds*1000).toISOString().slice(0,19)
const offset=(seconds=0)=>local(seconds)+'+08:00'
const proof={name:'演练.txt',content:'YWJj'}
const reason={reason:'教学演练核验原件'}
const dates={start:'2024-01-01',end:'2099-01-01',issuer:'模拟机构',proof}

assert.equal((await owner('/voyages')).total,0,'请使用新建验收库')
const ship=await staff('/vessels/1')
assert.equal(Number(ship.ownerId),2)
await west('/vessels/1',undefined,404)
for(const category of ['救生','消防','通信','导航']){
  const {version}=await staff('/vessels/1')
  await staff('/vessels/1/equipment',{shipVersion:version,code:'DEMO-'+version+'-'+category,category,
    quantity:6,available:6,expires:dates.end,proof})
}
const crew=[]
for(const duty of ['船长','轮机长','普通船员','普通船员','普通船员']){
  const n=crew.length+1
  const id=await staff('/crew',{name:'模拟船员'+n,number:'ZZ0000000'+n,phone:'1380000000'+n,docType:'海员证',port:1})
  crew.push(Number(id))
  for(const kind of ['COMPETENCY','INSURANCE']){
    await staff('/crew/'+id+'/certificates',{...dates,kind,serial:'DEMO-'+kind+n,
      scope:{duty,grade:duty==='普通船员'?duty:'一等',tonnage:100,power:150,operations:['围网']}})
  }
  const job={crew:id,vessel:1,duty,start:'2025-01-01T08:00:00',end:'2098-01-01T08:00:00'}
  if(n===1)await staff('/assignments',{...job,duty:'轮机长'},400)
  await staff('/assignments',job)
}
await west('/crew/'+crew[0],undefined,404)
console.log('M01–03 船舶、设备、五名船员、适任与保险核验完成')

async function certify(kind,latest=0){
  await staff('/certificates',{...dates,type:'V',subject:1,kind,serial:'DEMO-'+kind+latest,latest})
  const row=(await staff('/certificates?subject=V1&kind='+kind)).items.find(r=>r.level==='未核验'&&r.doc.revision===latest+1)
  await staff('/certificates/'+row.doc.id+'/verify',reason)
  return row.doc.id
}
await certify('REGISTRATION')
const fishing=await certify('FISHING')
const start=offset(3600)
const {zones}=await owner('/voyages/roster?'+new URLSearchParams({vessel:'1',at:start}))
assert.equal(zones.length,1)
const plan={vesselId:1,departPort:1,returnPort:1,start,end:offset(14400),
  zone:zones[0],operation:ship.operation,crew,contact:'模拟联系人'}
const trip=await owner('/voyages',{...plan,crew:crew.slice(0,4)})
const path='/voyages/'+trip.id
await west(path,undefined,404)
const submit=version=>owner(path+'/submit',{version})
const act=(actor,action,version,reason='',status=200)=>actor(path+'/actions',
  {version,action,reason,actualTime:offset(),actualPort:1},status)
const first=await submit(0)
assert.equal(first.audit.decision,'DENY')
console.log('首次提交',first.state,first.audit.decision)

await certify('INSPECTION')
const second=await submit(1)
assert.equal(second.audit.decision,'LIMIT')
await owner(path+'/edit',{version:2,plan})
assert.equal((await submit(3)).audit.decision,'ALLOW')
console.log('T04 禁止 → 限制 → 允许')

const approvals=await Promise.all([1,2].map(()=>act(staff,'APPROVE',4,'','status')))
assert.deepEqual(approvals.sort(),[200,409])
await staff('/certificates/'+fishing+'/revoke',reason)
const denied=await act(staff,'DEPART',5)
assert.equal(denied.state,'CORRECTION')
assert.equal(denied.audit.decision,'DENY')
await certify('FISHING',1)
assert.equal((await submit(6)).state,'PENDING')
assert.equal((await act(staff,'APPROVE',7)).state,'APPROVED')
assert.equal((await act(staff,'DEPART',8)).state,'AT_SEA')
console.log('T05 并发审批',approvals,'撤证拦截、换证出港通过')

const track='/tracking/'+trip.id
await west(track,undefined,404)
const deviceNo=await staff(track+'/device',{})
await staff('/tracking/fences',{code:'DEMO',kind:'BAN',name:'演练禁区',start:'2025-01-01T00:00:00',
  shape:{type:'Polygon',coordinates:[[[110,20],[111,20],[111,21],[110,21],[110,20]]]}})
// 采样时间必须位于出港和接收之间。
await sleep(5500)
const points=[109,110,110.5,112,110.5].map((lon,i)=>({msgNo:'D'+i,deviceNo,lon,lat:20.5,sampledAt:offset(i-4)}))
const sendPoints=()=>staff('/positions/batch',{source:'SIM',points})
assert.equal((await sendPoints()).accepted,5)
assert.equal((await sendPoints()).duplicates,5)
const alerts=(await staff(track)).alerts.filter(a=>a.kind==='BAN')
assert.equal(alerts.length,2)
assert.equal(alerts[1].occurrences,2)
const alert=alerts[0].id
const handle=track+'/alerts/'+alert
await staff(handle,{action:'CLAIM'})
console.log('T06 边界触发、恢复、再入与轨迹去重通过')

const incidents='/emergency/incidents'
const incident=await staff(incidents,{vessel:1,location:'演练禁区',summary:'入区核查',severity:2,handler:1,alert})
const issue=incidents+'/'+incident
await west(issue,undefined,404)
for(const [version,action] of ['RESPOND','FINISH','ARCHIVE'].entries())
  await staff(issue,{action,version,detail:'模拟处置记录',result:'已核实船位'})
await staff(handle,{action:'CONFIRM',reason:'船位已核实'})
const kind=await staff('/enforcement/kinds',{port:1,name:'进入演练禁区',type:'*',points:3,start:'2025-01-01'})
const register=()=>staff('/alerts/'+alert+'/violations',{vessel:1,kind:Number(kind.split(':')[1]),happened:local(),basis:901,facts:'演练事件',proof})
const violation=(await register()).id
assert.equal((await register()).id,violation)
await west('/enforcement/violations/'+violation,undefined,404)
console.log('M06→07→08 应急归档、告警转违规及去重通过')

await act(owner,'ARRIVE',9)
await act(staff,'CLOSE',10,'',400)
assert.equal((await act(staff,'CLOSE',10,'已核对返港，另一告警保留跟进')).state,'CLOSED')
assert.equal((await owner(path)).arrival.alerts,2)
const tasks='/enforcement/tasks'
const task=tasks+'/'+await staff(tasks,{vessel:1,assignee:2,violation,hazard:'禁区航线复核',
  requirement:'提交模拟复核材料',deadline:local(86400)})
await west(task,undefined,404)
const next='/voyages/'+(await owner('/voyages',plan)).id
const check=version=>owner(next+'/actions',{version,action:'PRECHECK'})
assert.equal((await check(0)).audit.decision,'LIMIT')
await owner(task,{version:0,action:'ACCEPT'})
for(const version of [1,3]){
  await sleep(1100)
  await owner(task,{version,action:'SUBMIT',completed:local(),detail:'第'+((version+1)/2)+'次举证',
    proof:{...proof,name:'材料'+((version+1)/2)+'.txt',content:version===1?'YWJj':'ZGVm'}})
  await staff(task,{version:version+1,action:version===1?'RETURN':'CLOSE',detail:version===1?'请补充材料':'核对通过'})
}
assert.equal((await check(1)).audit.decision,'ALLOW')
console.log('T13 异常返港核销、T10 退回补交与销号后复算通过')

const question='粤湛渔02118的历史审核记录'
const sessionId=await staff('/chat/sessions',{})
const history=await staff('/chat/stream',{sessionId,vessel:1,question})
assert(history.includes('event:facts')&&history.includes('出港核验'))
await west('/chat/sessions/'+sessionId,undefined,404)
const foreign=await west('/chat/stream',{sessionId:await west('/chat/sessions',{}),question})
assert(!foreign.includes('event:facts')&&!foreign.includes('南海星号'))
assert.equal((await owner(next+'/submit',{version:2})).state,'PENDING')
const range={start:local(-86400).slice(0,10),end:local().slice(0,10)}
const query='/dashboard?'+new URLSearchParams(range)
const dashboard=await staff(query)
assert.equal(dashboard.counts.PASS.total,2)
assert.equal(dashboard.counts.PASS.passed,1)
assert.equal(dashboard.counts.VIOLATION.total,1)
assert.equal(dashboard.counts.BOUNDARY.total,1)
assert.equal((await west(query)).counts.PASS.total,0)
const details=await staff(query+'&metric=PASS')
assert.deepEqual(details.items.map(r=>r.result).sort(),['允许','禁止'].sort())
console.log('T01 只读联查与跨港隔离，T12 首次合规率 1/2')

for(const kind of ['VOYAGE','ALERT','PENALTY','PASS']){
  const id=await staff('/exports',{kind,...range},202)
  const job='/exports/'+id
  await west(job+'/file',undefined,403)
  await owner(job+'/file',undefined,403)
  for(let i=0;i<40;i++){
    const {status,error}=await staff(job)
    if(status==='DONE')break
    assert.notEqual(status,'FAILED',error)
    await sleep(500)
  }
  const file=await staff(job+'/file')
  assert.deepEqual(Array.from(file.slice(0,2)),[80,75])
  console.log(kind,'生成完成',id)
}
