import {defineStore} from 'pinia'
import {ref} from 'vue'

interface Viewer {login:string;org:string;ports:string[];id:string;name:string;roles:string[];permissions:string[]}
export const useSession=defineStore('session',()=>{
  const user=ref<Viewer>()
  async function api<T>(path:string,body?:URLSearchParams | object,key?:string):Promise<T>{
    const options:RequestInit={cache:'no-store'}
    if(body){
      const csrf=await api<{token:string}>('/csrf')
      options.method='POST'
      const headers=new Headers({'X-CSRF-TOKEN':csrf.token})
      if(key)headers.set('Idempotency-Key',key)
      if(body instanceof URLSearchParams || body instanceof FormData) options.body=body
      else {headers.set('Content-Type','application/json');options.body=JSON.stringify(body)}
      options.headers=headers
    }
    const res=await fetch('/api/v1'+path,options)
    if(res.status===401) user.value=undefined
    if(res.status===503&&path.startsWith('/voyages'))throw Error('未完成核验，航次未变更。请联系监管员检查资料或规则后重试。')
    if(res.status>=500) throw Error('服务暂时不可用，请检查后端连接')
    const result=await res.json()
    if(!res.ok) throw Error(result.message||'请求未完成')
    return result.data
  }
  const unread=ref(0)
  async function summary(){
    const id=user.value?.id
    const data=await api<{unread:number;size:number}>('/access/notices/summary')
    if(user.value?.id===id)unread.value=data.unread
    return data
  }
  async function restore(){
    user.value=await api<Viewer>('/me')
  }
  async function login(username:string,password:string){
    await api('/sessions',new URLSearchParams({username,password}))
    await restore()
  }
  async function logout(){
    await api('/logout',new URLSearchParams())
    user.value=undefined
  }
  return {unread,summary,user,restore,login,logout,api}
})

