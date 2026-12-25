const fs = require("node:fs");
const vm = require("node:vm");
const assert = require("node:assert/strict");
const test = require("node:test");
function browser() {
  const event = () => ({addListener(fn){this.fire=fn}});
  const gate = {type:"extension",name:"CALT Gate (blocker)",enabled:false,id:"gate"};
  const data = {},closed=[],prompts=[];
  const api = {
    runtime:{onStartup:event(),onInstalled:event(),onMessage:event(),getURL:s=>"chrome-extension://self/"+s},
    management:{onEnabled:event(),onDisabled:event(),getAll:async()=>[gate]},
    storage:{session:{get:async()=>({...data}),set:async v=>Object.assign(data,v),remove:async k=>delete data[k]}},
    alarms:{onAlarm:event(),create(name,{when}){this.due=when;},clear:async()=>{}},
    tabs:{create:async t=>prompts.push(t),query:async()=>[],remove:async()=>{}},
    windows:{onCreated:event(),getAll:async opts=>{assert.equal(opts.windowTypes.join(),"normal");return [{id:1},{id:2}]},remove:async id=>closed.push(id)}
  };
  const clock={t:1000};
  vm.runInNewContext(fs.readFileSync(require.resolve("./gate_guard.js"),"utf8"),{chrome:api,console,Date:{now:()=>clock.t}});
  return {api,clock,gate,closed,prompts,check:()=>api.runtime.onStartup.fire()};
}
test("warn once, wait, then close normal profile windows",async()=>{
  const b=browser();
  b.api.management.onDisabled.fire(b.gate);
  await b.check();
  assert.equal(b.prompts.length,1);
  assert.equal(b.api.alarms.due,61000);
  b.clock.t=60999;await b.check();assert.deepEqual(b.closed,[]);
  b.clock.t++;await b.check();assert.deepEqual(b.closed,[1,2]);
});
test("re-enabling cancels close",async()=>{
  const b=browser();await b.check();b.gate.enabled=true;
  b.api.management.onEnabled.fire(b.gate);
  b.clock.t=70000;await b.check();assert.deepEqual(b.closed,[]);
});
test("unrelated extension and absent Gate never close",async()=>{
  const b=browser();b.gate.name="other";await b.check();
  b.clock.t=70000;await b.check();assert.equal(b.prompts.length,0);assert.deepEqual(b.closed,[]);
});
