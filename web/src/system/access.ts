import {ref,shallowRef} from 'vue'
import {useSession} from '../session'

export interface Choice {id:string;code:string;name:string}
export interface OrgOption {id:string;name:string;parentId:string|null}
export interface PortOption extends Choice {orgId:string}
export interface Permission extends Choice {parentId:string|null}
export interface Account {
  id:string; name:string; login:string; org:string; orgId:string; version:number
  enabled:boolean; roles:string[]; ports:string[]; initialized:boolean; created:string; lastLogin:string|null
}
export interface Role extends Choice {version:number;permissions:string[];members:number}
export interface Catalog {orgs:OrgOption[];roles:Role[];ports:PortOption[];permissions:Permission[]}
export function names(items:Choice[],ids:string[]){
  return items.filter(i=>ids.includes(i.id)).map(i=>i.name).join('、')||'—'
}
export const time=(value:string|null)=>value?.slice(0,19).replace('T',' ')||'暂无记录'

export function useCatalog(){
  const auth=useSession()
  const catalog=ref<Catalog>({orgs:[],roles:[],ports:[],permissions:[]})
  const problem=ref('')
  async function refresh(){
    problem.value=''
    try{catalog.value=await auth.api<Catalog>('/access')}
    catch(e){problem.value=(e as Error).message}
  }
  return {catalog,problem,refresh}
}

export function usePage<T,Extra=unknown>(path:string,received?:(data:Extra)=>void){
  const auth=useSession()
  const rows=shallowRef<T[]>([]),total=ref(0),page=ref(1),size=ref(10)
  const error=ref(''),loading=ref(false)
  let sequence=0,filters:Record<string,string>={}
  async function load(next=page.value):Promise<void>{
    const current=++sequence
    loading.value=true
    error.value=''
    try{
      const query=new URLSearchParams({...filters,page:String(next),size:String(size.value)})
      const data=await auth.api<{items:T[];total:number}&Extra>(path+'?'+query)
      if(current!==sequence)return
      if(!data.items.length&&next>1)return load(Math.max(1,Math.ceil(data.total/size.value)))
      received?.(data)
      rows.value=data.items
      total.value=data.total
      page.value=next
    }catch(e){if(current===sequence)error.value=(e as Error).message}
    finally{if(current===sequence)loading.value=false}
  }
  function search(values:Record<string,string>){
    filters=Object.fromEntries(Object.entries(values).filter(([,value])=>value))
    return load(1)
  }
  function resize(value:number){size.value=value;return load(1)}
  return {rows,total,page,size,loading,error,load,search,resize}
}
