import {HomeFilled,Ship,User,Key,Document,OfficeBuilding,Location,Collection,Clock,Setting,Bell,DataAnalysis,UserFilled,Postcard,Checked,Position,ChatLineRound} from '@element-plus/icons-vue'

export const pages=[
  {path:'/home',component:()=>import('./Overview.vue'),meta:{title:'档案概览',group:'工作台',icon:HomeFilled,permission:'fleet:read'}},
  {path:'/dashboard',component:()=>import('./analytics/Dashboard.vue'),meta:{title:'监管统计',group:'工作台',icon:DataAnalysis,permission:'analytics:read'}},
  {path:'/reports',component:()=>import('./analytics/Reports.vue'),meta:{title:'台账与报表',group:'工作台',icon:Document,permission:'report:export'}},
  {path:'/fleet',component:()=>import('./Fleet.vue'),meta:{title:'渔船档案',group:'基础档案',icon:Ship,permission:'fleet:read'}},
  {path:'/crew',component:()=>import('./crew/Crew.vue'),meta:{title:'船员管理',group:'基础档案',icon:UserFilled,permission:'crew:read'}},
  {path:'/licenses',component:()=>import('./license/Ledger.vue'),meta:{title:'证照台账',group:'基础档案',icon:Postcard,permission:'license:read'}},
  {path:'/voyages',component:()=>import('./voyage/Voyages.vue'),meta:{title:'出海报备',group:'出海审核',icon:Position,permission:'voyage:read'}},
  {path:'/rules',component:()=>import('./compliance/Rules.vue'),meta:{title:'合规规则',group:'出海审核',icon:Checked,permission:'rule:read'}},
  {path:'/tracking',component:()=>import('./Tracking.vue'),meta:{title:'船位监控',group:'动态监管',icon:Location,permission:'tracking:read'}},
  {path:'/emergency',component:()=>import('./Emergency.vue'),meta:{title:'气象与应急',group:'动态监管',icon:Bell,permission:'emergency:manage'}},
  {path:'/enforcement',component:()=>import('./Enforcement.vue'),meta:{title:'违规与整改',group:'动态监管',icon:Checked,permission:'enforcement:read'}},
  {path:'/chat',component:()=>import('./knowledge/Chat.vue'),meta:{title:'法规问答',group:'智能服务',icon:ChatLineRound,permission:'knowledge:chat'}},
  {path:'/documents',component:()=>import('./knowledge/Documents.vue'),meta:{title:'法规知识库',group:'智能服务',icon:Collection,permission:'knowledge:manage'}},
  {path:'/evaluations',component:()=>import('./knowledge/Evaluations.vue'),meta:{title:'检索评测',group:'智能服务',icon:DataAnalysis,permission:'knowledge:evaluate'}},
  {path:'/users',component:()=>import('./system/Users.vue'),meta:{title:'用户管理',group:'系统管理',icon:User,permission:'iam:manage'}},
  {path:'/roles',component:()=>import('./system/Roles.vue'),meta:{title:'角色权限',group:'系统管理',icon:Key,permission:'iam:manage'}},
  {path:'/orgs',component:()=>import('./system/Organizations.vue'),meta:{title:'机构管理',group:'系统管理',icon:OfficeBuilding,permission:'directory:org'}},
  {path:'/ports',component:()=>import('./system/Ports.vue'),meta:{title:'港口管理',group:'系统管理',icon:Location,permission:'directory:port'}},
  {path:'/dictionaries',component:()=>import('./system/Dictionaries.vue'),meta:{title:'数据字典',group:'系统管理',icon:Collection,permission:'dict:read'}},
  {path:'/settings',component:()=>import('./system/Settings.vue'),meta:{title:'系统参数',group:'系统管理',icon:Setting,permission:'settings:read'}},
  {path:'/login-logs',component:()=>import('./system/Logs.vue'),meta:{title:'登录日志',group:'系统审计',icon:Clock,permission:'iam:login'}},
  {path:'/logs',component:()=>import('./system/Logs.vue'),meta:{title:'操作日志',group:'系统审计',icon:Document,permission:'iam:audit'}},
  {path:'/messages',component:()=>import('./system/Messages.vue'),meta:{title:'消息中心',group:'个人服务',icon:Bell,permission:''}}
]
