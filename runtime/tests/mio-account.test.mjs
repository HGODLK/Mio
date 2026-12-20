import test from 'node:test';
import assert from 'node:assert/strict';
import { accountModel, agyWindows, codexWindows, claudeWindows } from '../agent-host/lib/agents/mio-login.mjs';

test('官方模型与服务商来源隔离',()=>{
  assert.ok(accountModel('["deepseek-account","flash"]'));
  assert.ok(!accountModel('["deepseek-official","flash"]'));
  assert.ok(!accountModel('["deskone-gateway","flash"]'));
});
test('按额度池解析窗口，不虚构缺失的限额',()=>{
  const rows=agyWindows({command:{data:{groups:[
    {name:'Gemini Models',buckets:[{window:'weekly',remaining_fraction:0.5}]},
    {name:'Claude and GPT models',buckets:[{window:'5h',remaining_fraction:0}]}
  ]}}});
  assert.equal(rows[0].utilization,0.5);
  assert.equal(rows[1].utilization,1);
  assert.deepEqual(codexWindows({primary:{windowDurationMins:10080,usedPercent:25,resetsAt:100}}),
    [{name:'weekly',utilization:0.25,resetsAt:100000}]);
});

test('Claude 区分未返回和已用完，百分数只换算一次',()=>{
  assert.deepEqual(claudeWindows({five_hour:null,seven_day:{utilization:100}}),
    [{name:'seven_day',utilization:1,resetsAt:undefined}]);
  assert.equal(claudeWindows({five_hour:{utilization:0}})[0].utilization,0);
});
