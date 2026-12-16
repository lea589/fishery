<script setup lang="ts">
import {ref} from 'vue'
import {ElInput} from 'element-plus'
defineProps<{initial?:boolean}>()
const password=ref(''),repeat=ref(''),checked=ref(false)
function valid(){
  return password.value.trim() && [...password.value].length>=12 && new TextEncoder().encode(password.value).length<=72
}
function value(){
  checked.value=true
  return valid() && repeat.value===password.value ? password.value : ''
}
defineExpose({value})
</script>
<template>
  <label class="field">{{initial?'初始密码':'新密码'}}
    <ElInput v-model="password" type="password" show-password autocomplete="new-password" placeholder="至少 12 个字符"/>
  </label>
  <small :class="{'field-error':checked&&!valid()}">至少 12 个字符，最多 72 个 UTF-8 字节</small>
  <label class="field">确认密码
    <ElInput v-model="repeat" type="password" show-password autocomplete="new-password" placeholder="再次输入密码"/>
  </label>
  <small v-if="(checked||repeat)&&password!==repeat" class="field-error" role="alert">两次输入的密码不一致</small>
</template>