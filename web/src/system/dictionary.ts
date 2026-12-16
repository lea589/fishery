export interface DictionaryRow {
  code:string
  name:string
  enabled:boolean
  sort:number
  builtin:boolean
  version:number
}
export interface DictionaryType extends DictionaryRow {count:number}
export interface DictionaryItem extends DictionaryRow {uses:number}
export const dictionaryPath='/access/dictionaries'
export const itemPath=(type:string)=>dictionaryPath+'/'+encodeURIComponent(type)+'/items'
export function codeLimit(type?:string){
  if(type==='VESSEL_STATUS')return 24
  if(type==='VESSEL_TYPE'||type==='OPERATION_TYPE')return 32
  return 48
}
