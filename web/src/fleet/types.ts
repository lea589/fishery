export interface Choice{id:string;name:string;code:string}
export interface Catalog{managed:Choice[];ports:Choice[];owners:Choice[];zones:Choice[];agents:Choice[]}
export interface Vessel{
  id:string;number:string;name:string;port:string;operation:string;status:string;tonnage:number
  registry:string;owner:string;type:string;ground:string;length:number;power:number
  ownerId:string;portId:string;registryId:string;version:number
}
export interface Equipment{id:string;code:string;category:string;quantity:number;available:number;usable:number;expires:string|null;verifier:string;fileName:string|null;version:number}
export interface History{time:string;port:string;status:string;facts:Record<string,string|number|string[]>}
export interface Dossier{ship:Vessel;manages:boolean;verified:string;zones:string[][];history:History[];delegates?:string[][];equipment:Equipment[];crew:string[][];certs:string[][];voyages:string[][];violations:string[][]}
export const actions:Record<string,string>={VERIFY:'核验入册',DISABLE:'停用',REOPEN:'恢复待核验',CANCEL:'注销',TRANSFER:'转港',DELEGATE:'新增代办',REVOKE:'撤销代办',CREATE:'新建档案',EDIT:'编辑档案'}
export const categories=['救生','消防','通信','导航']
export function download(name:string,blob:Blob){
  const link=document.createElement('a')
  link.href=URL.createObjectURL(blob)
  link.download=name;link.click()
  setTimeout(()=>URL.revokeObjectURL(link.href),30000)
}
