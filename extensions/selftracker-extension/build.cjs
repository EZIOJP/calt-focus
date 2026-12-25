const fs=require("fs");
const parts=["gate_policy.js","telemetry.js","background.js","gate_guard.js"];
const out="// AUTO-GENERATED for selftracker-extension - do not edit.\n// Source parts: "+parts.join(", ")+"\n";
fs.writeFileSync("service_worker.js",out+parts.map(p=>"\n// ----- begin "+p+" -----\n"+fs.readFileSync(p,"utf8").trimEnd()+"\n// ----- end "+p+" -----\n").join(""));
