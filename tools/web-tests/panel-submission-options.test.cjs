const {test}=require('node:test');
const assert=require('node:assert/strict');
const vm=require('node:vm');
const fs=require('node:fs');
const source=fs.readFileSync('app/src/main/assets/web/panel.js','utf8').split('(async()=>{try{const info=await api')[0];
function setup(values={}) {
  let requests=0;
  const defaults={'#links':'https://example.invalid/owned.bin','#add-schedule-kind':'NONE','#add-schedule-start':'','#add-schedule-end':'','#add-daily-start':'01:00','#add-daily-end':'07:00','#add-limit-value':'','#add-limit-unit':'MB/s'};
  const fields=Object.fromEntries(Object.entries({...defaults,...values}).map(([key,value])=>[key,{value,disabled:false}]));
  const document={addEventListener(){},querySelector:s=>s==='[name="add-start"]:checked'?{value:'now'}:fields[s]||{},querySelectorAll:()=>[]};
  const context=vm.createContext({crypto:require('node:crypto').webcrypto,AbortSignal,document,localStorage:{getItem:()=>null},navigator:{},setTimeout,clearTimeout,setInterval(){},fetch:async()=>{requests++;throw Error('Unexpected network dispatch')}});
  vm.runInContext(source,context);
  vm.runInContext("state.cookieSession=true;state.snapshot={zone:'Asia/Tehran'}",context);
  return {context,fields,get requests(){return requests}};
}
test('the browser submits the draft unchanged and retains it when the phone rejects it',async()=>{
 const x=setup({'#add-limit-value':'-2'});
 vm.runInContext(`document.querySelector('#links').isConnected=true;
 const lookup=document.querySelector;
 document.querySelector=s=>s==='#modal'?{querySelectorAll:()=>[]}:s.includes('submit-links')?{isConnected:true}:lookup(s);
 api=async(path,body)=>{globalThis.sent=body;throw Error('Rejected by phone')}`,x.context);
 await assert.rejects(vm.runInContext("act('submit-links')",x.context),/Rejected by phone/);
 assert.equal(x.context.sent.speedLimit.value,'-2');
 assert.equal(x.fields['#links'].value,'https://example.invalid/owned.bin');
 assert.equal(x.fields['#links'].disabled,false);
});
test('overnight daily and decimal speed options preserve phone zone and selected unit',()=>{
  const x=setup({'#add-schedule-kind':'DAILY','#add-daily-start':'23:00','#add-daily-end':'06:30','#add-limit-value':'0.5','#add-limit-unit':'MB/s'});
  const result=JSON.parse(vm.runInContext('JSON.stringify(readSubmissionOptions())',x.context));
  assert.deepEqual(result,{schedule:{kind:'DAILY',startTime:'23:00',endTime:'06:30',zone:'Asia/Tehran'},speedLimit:{value:'0.5',unit:'MB/s'}});
});
