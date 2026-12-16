import {createApp} from 'vue'
import {createPinia} from 'pinia'
import {createRouter,createWebHashHistory} from 'vue-router'
import 'element-plus/dist/index.css'
import './fishery.css'
import './style.css'
import App from './App.vue'
import {pages} from './navigation'

const router=createRouter({history:createWebHashHistory(),routes:[
  ...pages,
  {path:'/:pathMatch(.*)*',redirect:'/home'}
]})
createApp(App).use(createPinia()).use(router).mount('#app')

