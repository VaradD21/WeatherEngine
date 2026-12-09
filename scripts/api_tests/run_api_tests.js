#!/usr/bin/env node
const { TestClient, BASE_URL } = require('./client');
const { runTestSuite } = require('./test_battery');

async function main() {
  const args = process.argv.slice(2);
  let targetUrl = process.env.BASE_URL || BASE_URL;
  let isFull = false;

  for (let i = 0; i < args.length; i++) {
    if (args[i] === '--base-url' && args[i + 1]) {
      targetUrl = args[i + 1];
      i++;
    } else if (args[i] === '--full') {
      isFull = true;
    }
  }

  console.log('================================================================');
  console.log(' WeatherEngine Automated API QA Test Suite');
  console.log(` Target Base URL: ${targetUrl}`);
  console.log(` Mode: ${isFull ? 'FULL' : 'STANDARD'}`);
  console.log('================================================================\n');

  const client = new TestClient(targetUrl);
  const results = await runTestSuite(client, { isFull });

  let passCount = 0;
  let failCount = 0;

  console.log('ID        | STATUS | DESCRIPTION');
  console.log('----------+--------+---------------------------------------------------');
  for (const r of results) {
    const status = r.passed ? '\x1b[32mPASS\x1b[0m  ' : `\x1b[31mFAIL [${r.severity}]\x1b[0m`;
    console.log(`${r.id.padEnd(9)} | ${status} | ${r.description}`);
    if (!r.passed) {
      console.log(`          | Expected: ${r.expected} | Actual: ${r.actual}`);
    }
    if (r.passed) passCount++;
    else failCount++;
  }

  console.log('\n================================================================');
  console.log(` TOTALS: ${passCount} PASSED / ${failCount} FAILED / ${results.length} TOTAL`);
  console.log('================================================================');

  if (failCount > 0) {
    console.log('\nSUMMARY OF FAILS:');
    const fails = results.filter(r => !r.passed);
    fails.forEach((f, idx) => {
      console.log(`${idx + 1}. [${f.severity}] ${f.id} - ${f.description}`);
      console.log(`   Expected: ${f.expected} | Actual: ${f.actual}`);
    });
  }

  // Generate JSON report for CI/CD
  const fs = require('fs');
  const path = require('path');
  const reportPath = path.join(__dirname, 'test_results.json');
  fs.writeFileSync(reportPath, JSON.stringify({ targetUrl, passCount, failCount, results }, null, 2));
  console.log(`\nDetailed test results saved to: ${reportPath}`);

  process.exit(failCount > 0 ? 1 : 0);
}

main().catch(err => {
  console.error('Fatal execution error in test runner:', err);
  process.exit(2);
});
