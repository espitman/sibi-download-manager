const {test}=require('node:test');
const assert=require('node:assert/strict');
const vm=require('node:vm');
const fs=require('node:fs');
const source=fs.readFileSync('app/src/main/assets/web/panel.js','utf8').split('(async()=>{try{const info=await api')[0];

test('queue storage displays phone values, including unknowns, and refreshes on request',async()=>{
  const area={isConnected:true},modal={open:false,close(){this.open=false;}};
  const document={addEventListener(){},querySelectorAll:()=>[],querySelector:s=>({'#queue-space':area,'#modal':modal}[s])};
  const context=vm.createContext({document,localStorage:{getItem:()=>null},navigator:{},setInterval(){},setTimeout,clearTimeout,modal});
  vm.runInContext(source,context);
  vm.runInContext(`
    showModal=()=>{modal.open=true};
    let count=0;
    api=async path=>{
      if(path!=='queue/storage')throw Error('wrong endpoint');
      return {summary:'2 in queue',sections:[{title:'Phone',values:[{label:'Free now',value:++count+' GB'}]},
        {title:'<USB>',values:[{label:'Final files',value:'Unknown'}],warning:'Free space unavailable'}]};
    };
  `,context);
  await vm.runInContext("act('queue-storage')",context);
  assert.match(area.innerHTML,/1 GB/);
  assert.match(area.innerHTML,/&lt;USB&gt;/);
  assert.match(area.innerHTML,/Unknown/);
  assert.match(area.innerHTML,/Free space unavailable/);
  await vm.runInContext("act('queue-storage')",context);
  assert.match(area.innerHTML,/2 GB/);
  modal.close();area.isConnected=false;
});
