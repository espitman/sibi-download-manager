const {test}=require('node:test');
const assert=require('node:assert/strict');
const vm=require('node:vm');
const fs=require('node:fs');
const crypto=require('node:crypto').webcrypto;
const source=fs.readFileSync('app/src/main/assets/web/panel.js','utf8').split('(async()=>{try{const info=await api')[0];
function setup(){
  const input={value:'https://example.invalid/first',isConnected:true};
  const output={textContent:'',innerHTML:'',isConnected:true};
  const modal={open:true};let resolve,requests=0;
  const document={addEventListener(){},querySelector:s=>({'#links':input,'#http-review':output,'#modal':modal}[s]),querySelectorAll:()=>[]};
  const context=vm.createContext({AbortSignal,document,localStorage:{getItem:()=>null},navigator:{},crypto,setTimeout,clearTimeout,setInterval(){},fetch:async()=>{requests++;return new Promise(r=>resolve=r)}});
  vm.runInContext(source,context);vm.runInContext('state.cookieSession=true',context);
  return {context,input,output,modal,get requests(){return requests},reply(){resolve({ok:true,status:200,json:async()=>({results:[{ready:true,name:'first.bin',size:128,line:1}]})})}};
}
test('late metadata never overwrites changed links or a closed dialog',async()=>{
  for(const closed of [false,true]){
    const x=setup(),pending=vm.runInContext('reviewLinks()',x.context);
    if(closed)x.modal.open=false;else x.input.value='https://example.invalid/second';
    x.reply();await pending;
    assert.equal(x.requests,1);assert.equal(x.output.innerHTML,'');
    assert.equal(vm.runInContext('state.reviewingLinks',x.context),false);
  }
});
test('ready rows display name and size without dispatching a submission',async()=>{
  const x=setup(),pending=vm.runInContext('reviewLinks()',x.context);
  x.reply();await pending;
  assert.equal(x.requests,1);assert.match(x.output.innerHTML,/first.bin/);assert.match(x.output.innerHTML,/128 B/);
  assert.equal(x.input.value,'https://example.invalid/first');
  assert.equal(vm.runInContext('Boolean(state.httpSubmitting)',x.context),false);
});
test('an expired apply clears the old success review and action but keeps the replacement URL',async()=>{
 const x=setup();
 vm.runInContext(`
  let removed=false;
  const linkInput={value:'https://example.invalid/new'},review={textContent:'Link is valid'},error={textContent:''},apply={disabled:false,remove(){removed=true;}};
  document.querySelector=s=>({'#refresh-url':linkInput,'#link-review':review,'#link-error':error,'[data-action="apply-link"]':apply}[s]||null);
  document.querySelectorAll=()=>[];
  state.linkReview={review:'expired-token',preserve:true};
  api=async()=>{throw new Error('Link review expired. Check the link again');};
 `,x.context);
 await vm.runInContext("act('apply-link')",x.context);
 assert.equal(vm.runInContext('state.linkReview',x.context),null);
 assert.equal(vm.runInContext('review.textContent',x.context),'');
 assert.match(vm.runInContext('error.textContent',x.context),/expired/);
 assert.equal(vm.runInContext('removed',x.context),true);
 assert.equal(vm.runInContext('linkInput.value',x.context),'https://example.invalid/new');
});

test('existing download controls follow the phone and separate copy is reversible',async()=>{
 const x=setup();
 vm.runInContext(`
   const choices=[{id:'one',name:'<file>',status:'Paused',actions:[{key:'Copy',label:'Separate copy'}]}];
   api=async()=>({results:[{ready:true,choices,name:'file',size:10,line:1,lines:[0]}]});
   document.querySelector('#http-review').querySelectorAll=()=>[];
 `,x.context);
 await vm.runInContext('reviewLinks()',x.context);
 assert.match(x.output.innerHTML,/Separate copy/);
 assert.match(x.output.innerHTML,/&lt;file&gt;/);
 assert.doesNotMatch(x.output.innerHTML,/Resume|Open file/);
 const copy=()=>vm.runInContext("existingChoice({dataset:{row:'0',choice:'0',key:'Copy'}})",x.context);
 await copy();
 assert.equal(vm.runInContext('state.linkDraft.copies[0][0]',x.context),'one');
 await copy();
 assert.equal(vm.runInContext('state.linkDraft.copies[0]',x.context),undefined);
 assert.equal(x.input.value,'https://example.invalid/first');
});

test('batch skip applies the phone preview, preserves errors, and can be undone without submitting',async()=>{
  const x=setup();
  const original='https://example.invalid/a\ninvalid\nhttps://example.invalid/a\nhttps://example.invalid/b';
  x.input.value=original;
  const notice={innerHTML:'',textContent:''};
  x.context.notice=notice;
  x.context.Event=class {};
  vm.runInContext(`
    const query=document.querySelector;
    document.querySelector=s=>s==='#skip-result'?notice:query(s);
    document.querySelector('#links').dispatchEvent=()=>{scheduleLinkReview();clearTimeout(state.linkReviewTimer);};
    api=async path=>{
      if(path!=='downloads/review')throw Error('Unexpected submission');
      return {results:[],skipPlan:{keep:[1,3],preview:'2 to skip',summary:'2 skipped'}};
    };
  `,x.context);
  await vm.runInContext('reviewLinks()',x.context);
  assert.match(x.output.innerHTML,/2 to skip/);
  assert.equal(x.input.value,original);
  await vm.runInContext("act('skip-duplicates')",x.context);
  assert.equal(x.input.value,'invalid\nhttps://example.invalid/b');
  assert.match(notice.innerHTML,/2 skipped/);
  await vm.runInContext("act('undo-skip-duplicates')",x.context);
  assert.equal(x.input.value,original);
  assert.equal(x.requests,0);
});
