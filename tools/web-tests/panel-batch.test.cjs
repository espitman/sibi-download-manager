const {test}=require('node:test');
const assert=require('node:assert/strict');
const vm=require('node:vm');
const fs=require('node:fs');
const source=fs.readFileSync('app/src/main/assets/web/panel.js','utf8').split('(async()=>{try{const info=await api')[0];

function setup(){
  const nodes=new Map();
  const document={addEventListener(){},querySelectorAll:()=>[],querySelector(key){
    if(!nodes.has(key))nodes.set(key,{value:'',isConnected:true,addEventListener(){},querySelectorAll:()=>[]});
    return nodes.get(key);
  }};
  const c=vm.createContext({document,AbortSignal,localStorage:{getItem:()=>null},navigator:{},setTimeout,clearTimeout,setInterval(){}});
  vm.runInContext(source,c);
  return c;
}

test('generator renders phone-provided numeric choices and warning verbatim',async()=>{
  const c=setup();
  vm.runInContext("api=async(path,body)=>({parts:[{label:'Episode · 01',offset:17}],preferred:17,warning:'Signed link',pattern:'{name}{ext}',tokens:['{name}']})",c);
  await c.batchAction('batch-inspect');
  assert.match(c.document.querySelector('#batch-offset').innerHTML,/value="17" selected/);
  assert.equal(c.document.querySelector('#batch-warning').textContent,'Signed link');
});

test('batch form sends edited rows and retains only failures reported by Android',async()=>{
  const c=setup();
  const draft={index:8,url:'https://example.invalid/a',original:'original.mp4'};
  const row={draft,querySelector:key=>({checked:true,value:key==='.batch-link'?'https://example.invalid/b':'renamed.mp4'})};
  c.document.querySelector('#batch-rows').querySelectorAll=()=>[row];
  c.document.querySelector('#group-name').value='series › berlin › s01';
  vm.runInContext("state.addDestination={id:'folder-ref'};refresh=async()=>{};renderBatchRows=(_,data)=>globalThis.remaining=data;api=async(path,body)=>{globalThis.sent={path,body};return {added:0,remaining:[{index:8,status:'Retry'}]}}",c);
  await c.batchAction('batch-add');
  assert.equal(c.sent.path,'batch/add');
  assert.equal(c.sent.body.folder,'folder-ref');
  assert.equal(c.sent.body.group,'series › berlin › s01');
  assert.equal(c.sent.body.rows[0].original,'');
  assert.equal(c.remaining[0].overrideName,'renamed.mp4');
  assert.equal(c.remaining[0].status,'Retry');
  await c.batchAction('batch-cancel');
  assert.equal(c.sent.path,'batch/cancel');
});
