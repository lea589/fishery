import {ElMessage,ElMessageBox} from 'element-plus'
import type {OrgOption} from './access'
import {useSession} from '../session'

export interface Org extends OrgOption {version:number;accounts:number;ports:number}
export interface Port {id:string;name:string;code:string;orgId:string;version:number;accounts:number;vessels:number;registries:number}

export function paths(orgs:OrgOption[]){
  const byId=new Map(orgs.map(o=>[o.id,o]))
  return orgs.map(o=>{
    const ids=new Set<string>(),parts:string[]=[]
    let cursor:OrgOption|undefined=o
    while(cursor&&!ids.has(cursor.id)){
      ids.add(cursor.id)
      parts.unshift(cursor.name)
      cursor=cursor.parentId?byId.get(cursor.parentId):undefined
    }
    return {id:o.id,label:parts.join(' / '),ids}
  })
}

export function useRemoval(reload:()=>Promise<void>){
  const auth=useSession()
  return async (row:Org|Port)=>{
    const port='code' in row
    const label=port?'港口':'机构'
    const confirmed=await ElMessageBox.confirm('将删除'+label+'“'+row.name+'”。此操作无法撤销。','删除'+label,
      {type:'warning',confirmButtonText:'确认删除',cancelButtonText:'取消',confirmButtonClass:'el-button--danger'}).then(()=>true,()=>false)
    if(!confirmed)return
    try{
      await auth.api('/access/'+(port?'ports':'orgs')+'/'+row.id+'/delete',{version:row.version})
      ElMessage.success(label+'已删除')
    }catch(e){ElMessage.error((e as Error).message)}
    await reload()
  }
}
