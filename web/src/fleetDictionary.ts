import {computed,ref} from 'vue'
import {useSession} from './session'

interface Option {type:string;code:string;name:string;enabled:boolean}
export function useFleetDictionary(){
  const auth=useSession()
  const options=ref<Option[]>([])
  const problem=ref(false)
  async function loadOptions(){
    try{
      options.value=await auth.api<Option[]>('/vessels/dictionaries')
      problem.value=false
    }catch{problem.value=true}
  }
  function label(type:string,value:string){
    return options.value.find(o=>o.type===type&&o.code===value)?.name||value
  }
  // History filters intentionally include retired options with a visible marker.
  const choices=(type:string)=>computed(()=>options.value.filter(o=>o.type===type))
  return {loadOptions,problem,label,statuses:choices('VESSEL_STATUS'),types:choices('VESSEL_TYPE'),operations:choices('OPERATION_TYPE')}
}
