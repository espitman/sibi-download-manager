const {test}=require('node:test');
const assert=require('node:assert/strict');
const vm=require('node:vm');
const fs=require('node:fs');
const source=fs.readFileSync('app/src/main/assets/web/panel.js','utf8').split('(async()=>{try{const info=await api')[0];
const context=vm.createContext({AbortSignal,document:{addEventListener(){}},localStorage:{getItem:()=>null},setTimeout,clearTimeout,setInterval(){}});
vm.runInContext(source,context);
test('ETA comes from the phone even when browser metrics imply a different result',()=>{
 context.fixture={downloaded:0,total:1000,speed:1,eta:'00:04'};
 assert.equal(vm.runInContext('remainingTime(fixture)',context),'00:04');
 assert.equal(vm.runInContext('remainingTime({total:1000,speed:1})',context),'—');
});
test('offline hides the estimate until reconnected',()=>{
 assert.equal(vm.runInContext("state.offline=true;remainingTime({eta:'00:04'})",context),'—');
 assert.equal(vm.runInContext("state.offline=false;remainingTime({eta:'00:04'})",context),'00:04');
});
