/**
 * Performance benchmarking script for Section K
 */
const { TestClient, BASE_URL } = require('./client');

async function benchmarkEndpoint(client, name, method, path, options, count = 50) {
  const durations = [];
  let errorCount = 0;
  let totalBytes = 0;

  for (let i = 0; i < count; i++) {
    const res = await client.request(method, path, options);
    durations.push(res.durationMs);
    totalBytes += (res.rawText || '').length;
    if (res.status >= 500 || res.status === 0) {
      errorCount++;
    }
  }

  durations.sort((a, b) => a - b);
  const p50 = durations[Math.floor(count * 0.5)];
  const p95 = durations[Math.floor(count * 0.95)];
  const p99 = durations[Math.floor(count * 0.99)];
  const avg = Math.round(durations.reduce((a, b) => a + b, 0) / count);
  const avgBytes = Math.round(totalBytes / count);

  return {
    name,
    count,
    p50,
    p95,
    p99,
    avg,
    errorCount,
    avgBytes
  };
}

async function benchmarkConcurrency(client, path, token, concurrency = 20) {
  const start = performance.now();
  const promises = Array.from({ length: concurrency }, () =>
    client.get(path, { token, timeout: 30000 })
  );
  const results = await Promise.all(promises);
  const totalDuration = (performance.now() - start) / 1000;
  const errorCount = results.filter(r => r.status >= 500 || r.status === 0).length;
  const durations = results.map(r => r.durationMs).sort((a, b) => a - b);

  return {
    concurrency,
    totalDurationSec: totalDuration.toFixed(2),
    rps: (concurrency / totalDuration).toFixed(2),
    errorRate: ((errorCount / concurrency) * 100).toFixed(1) + '%',
    p50: durations[Math.floor(concurrency * 0.5)],
    p95: durations[Math.floor(concurrency * 0.95)]
  };
}

async function runPerf() {
  const client = new TestClient();
  console.log('Running Performance Benchmarking against', client.baseUrl);

  // Authenticate once
  const signup = await client.post('/api/auth/signup', {
    email: `perf_${Date.now()}@example.com`,
    password: 'Password123!'
  });
  const token = signup.body?.token;

  console.log('\n--- K1: Sequential Latency Table (50 iterations per endpoint) ---');
  const endpoints = [
    { name: 'GET /actuator/health', method: 'GET', path: '/actuator/health' },
    { name: 'POST /api/auth/login', method: 'POST', path: '/api/auth/login', options: { body: { email: signup.body.email, password: 'Password123!' } } },
    { name: 'GET /api/users/me/personas', method: 'GET', path: '/api/users/me/personas', options: { token } },
    { name: 'GET /api/users/me/preferences', method: 'GET', path: '/api/users/me/preferences', options: { token } },
    { name: 'GET /api/users/me/health-profile', method: 'GET', path: '/api/users/me/health-profile', options: { token } },
    { name: 'GET /api/users/me/location-history/recent', method: 'GET', path: '/api/users/me/location-history/recent', options: { token } }
  ];

  const table = [];
  for (const ep of endpoints) {
    const res = await benchmarkEndpoint(client, ep.name, ep.method, ep.path, ep.options, 30);
    table.push(res);
    console.log(`- ${ep.name.padEnd(45)} | p50: ${res.p50}ms | p95: ${res.p95}ms | p99: ${res.p99}ms | AvgSize: ${res.avgBytes}B`);
  }

  console.log('\n--- K2: Concurrency Ramp (Homepage & Weather) ---');
  const c10 = await benchmarkConcurrency(client, '/api/homepage?lat=18.52&lon=73.85', token, 10);
  console.log('Concurrency 10:', c10);
  const c30 = await benchmarkConcurrency(client, '/api/homepage?lat=18.52&lon=73.85', token, 30);
  console.log('Concurrency 30:', c30);

  const fs = require('fs');
  fs.writeFileSync('E:/weatherengine-backend/scripts/api_tests/perf_results.json', JSON.stringify({ table, c10, c30 }, null, 2));
}

runPerf().catch(console.error);
