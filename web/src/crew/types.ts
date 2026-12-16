export interface Member {
  id:string;name:string;docType:string;number:string;phone:string;port:string;portId:string
  vessel:string|null;duty:string|null;insurance:string|null;version:number;registered:boolean
}
export interface Job{id:string;vessel:string;duty:string;start:string;end:string|null;state:string;version:number}
export interface Scope{duty:string;grade:string;tonnage:number;power:number;operations:string[]}
export interface Certificate{checked:boolean;id:string;kind:string;serial:string;issuer:string;start:string;end:string;revision:number;status:string;scope:Scope|null}
export interface RecordData{today:string;member:Member;jobs:Job[];certs:Certificate[]}
interface Choice{id:string;code:string;name:string}
interface Ship extends Choice{status:string;power:number;tonnage:number;operation:string}
export interface Options{ports:Choice[];vessels:Ship[];grades:string[];duties:string[];operations:string[]}
export type Mode='create'|'edit'|'cert'|'bind'|'close'|'reveal'
export const titles={create:'新增船员',edit:'编辑船员',cert:'登记证照',bind:'绑定任职',close:'办理下船',reveal:'查看完整信息'}
export const dateTime=(s:string)=>s.replace('T',' ').slice(0,19)
export const kindName=(k:string)=>k==='INSURANCE'?'保险凭证':'适任证书'

// The server returns newest verification first. A revocation blocks fallback.
export function applicable(record:RecordData,kind:string,day=record.today){
  return record.certs.find(c=>c.kind===kind&&c.start<=day&&(c.status==='REVOKED'||(c.status==='VERIFIED'&&c.checked)))
}
export function state(record:RecordData,c:Certificate){
  if(c.status==='REVOKED'||c.status==='WITHDRAWN')return '已撤销'
  if(c.status==='ARCHIVED')return '已归档'
  if(!c.checked||c.status!=='VERIFIED')return '待核验'
  if(c.start>record.today)return '未生效'
  if(applicable(record,c.kind)?.id!==c.id)return '历史版本'
  return c.end<record.today?'已过期':'当前有效'
}
