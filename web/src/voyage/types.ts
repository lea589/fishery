import type {Receipt} from '../compliance/types'
export const states:Record<string,string>={NEW:'新建',DRAFT:'草稿',CORRECTION:'待补正',PENDING:'待审批',APPROVED:'待出港',
  AT_SEA:'在海',RETURNED:'待核销',CLOSED:'已结束',CANCELLED:'已取消'}
export const actions:Record<string,string>={CREATE:'新建航次',EDIT:'编辑报备',PRECHECK:'预检',SUBMIT:'提交报备',APPROVE:'批准',
  DEPART:'确认出港',ARRIVE:'申报回港',REQUEST_REVIEW:'申请复核',RECHECK:'复核重算',RETURN:'退回补正',WITHDRAW:'撤回',
  CANCEL:'取消航次',CLOSE:'核销',REJECT_ARRIVAL:'退回回港申报'}
export const local=(hours=0)=>new Date(Date.now()+(8+hours)*3600000).toISOString().slice(0,19)
export const beijing=(s:string)=>/(Z|[+-]\d{2}:\d{2})$/.test(s)
  ?new Date(Date.parse(s)+8*3600000).toISOString().slice(0,19):s.slice(0,19)
export const time=(s:string)=>s?beijing(s).replace('T',' '):'—'
export interface Options{boats:{id:number;name:string;operation:string;port:number}[];ports:{id:number;name:string}[]}
export interface Member{id:number;name:string;duty:string}
export interface Plan{vesselId:number;departPort:number;returnPort:number;start:string;end:string;zone:string;operation:string;crew:number[];contact:string}
export interface Row{id:number;number:string;boat:string;port:string;state:string;start:string;end:string;applicant:string;decision:string;revision:number;status:string}
export interface Detail{
  boat:string
  trip:{id:number;number:string;port:number;state:string;status:string;revision:number;version:number;plan:Plan;departed:string;arrived:string;actualPort:number}
  actions:string[]
  members:Member[]
  forms:{revision:number;form:{plan:Plan;members:Member[];remark:string}}[]
  audits:{id:number;stage:string;facts:{consistent?:boolean;manifest?:{plan:Plan;members:Member[]};revision:number|null;snapshot:Receipt['snapshot']}}[]
  events:{actor:string;action:string;before:string;after:string;reason:string;time:string;auditId:number}[]
  arrival?:{points:number;alerts:number;track:string;exceptions:string[]}
}
