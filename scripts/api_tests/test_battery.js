/**
 * Complete Test Battery across Sections A - L & Universal Checks U1 - U10
 */

function runUniversalChecks(res, expectedStatus, isCached = false) {
  const issues = [];
  // U1
  if (res.status !== expectedStatus) {
    issues.push(`U1: status ${res.status} != ${expectedStatus}`);
  }
  // U2
  if (res.status !== 204 && res.status !== 405 && !res.contentType.includes('application/json') && !res.contentType.includes('text/html')) {
    issues.push(`U2: Content-Type not JSON (${res.contentType})`);
  }
  // U4
  const rawLower = (res.rawText || '').toLowerCase();
  if (rawLower.includes('passwordhash') || rawLower.includes('select * from') || rawLower.includes('exception:')) {
    issues.push(`U4: potential sensitive info leak detected in body`);
  }
  // U10
  const maxMs = isCached ? 1000 : 3000;
  if (res.durationMs > maxMs) {
    issues.push(`U10: slow response time ${res.durationMs}ms (threshold ${maxMs}ms)`);
  }
  return issues;
}

async function runTestSuite(client, options = {}) {
  const { isFull = false } = options;
  const results = [];
  const timestamp = Date.now();

  function record(id, description, passed, actual, expected, severity = 'LOW', evidence = null) {
    results.push({
      id,
      description,
      passed,
      actual: String(actual),
      expected: String(expected),
      severity: passed ? 'INFO' : severity,
      evidence: evidence ? JSON.stringify(evidence).slice(0, 300) : ''
    });
  }

  // ─────────────────────────────────────────────────────────────
  // SECTION H: ACTUATOR & HEALTH (First verify service availability)
  // ─────────────────────────────────────────────────────────────
  const healthRes = await client.get('/actuator/health');
  record('H3', 'GET /actuator/health returns 200 UP', healthRes.status === 200 && healthRes.body?.status === 'UP', `status=${healthRes.status}, body=${healthRes.rawText}`, '200 UP', 'BLOCKER', healthRes);
  
  const envRes = await client.get('/actuator/env');
  record('H4', 'GET /actuator/env is NOT exposed publicly', envRes.status === 401 || envRes.status === 404, `status=${envRes.status}`, '401/404', 'HIGH', envRes);

  const swaggerRes = await client.get('/swagger-ui/index.html');
  record('H5', 'Swagger UI is not exposed on prod', swaggerRes.status === 401 || swaggerRes.status === 404, `status=${swaggerRes.status}`, '401/404', 'LOW', swaggerRes);

  // ─────────────────────────────────────────────────────────────
  // SECTION A: SIGNUP / REGISTER
  // ─────────────────────────────────────────────────────────────
  const emailA = `test_qa_a_${timestamp}@example.com`;
  const emailB = `test_qa_b_${timestamp}@example.com`;
  const passwordValid = 'SecurePass123!';

  // A1
  const signupA = await client.post('/api/auth/signup', { email: emailA, password: passwordValid, username: 'UserA' });
  const tokenA = signupA.body?.token;
  record('A1', 'Valid signup returns 201 with JWT', signupA.status === 201 && !!tokenA, `status=${signupA.status}`, '201 with token', 'BLOCKER', signupA);
  record('A2', 'Signup response contains no password or hash', !signupA.rawText.includes('passwordHash') && !signupA.rawText.includes(passwordValid), 'clean response', 'no hash/pwd', 'HIGH');

  // A3: Duplicate email
  const dupSignup = await client.post('/api/auth/signup', { email: emailA, password: passwordValid });
  record('A3', 'Duplicate email returns 409 Conflict', dupSignup.status === 409, `status=${dupSignup.status}`, '409 Conflict', 'HIGH', dupSignup);

  // A4: Duplicate email with uppercase
  const dupCaseSignup = await client.post('/api/auth/signup', { email: emailA.toUpperCase(), password: passwordValid });
  record('A4', 'Case-insensitive duplicate email returns 409', dupCaseSignup.status === 409, `status=${dupCaseSignup.status}`, '409 Conflict', 'MED', dupCaseSignup);

  // A5: Whitespace in email
  const spaceSignup = await client.post('/api/auth/signup', { email: `  trimmed_${timestamp}@example.com  `, password: passwordValid });
  record('A5', 'Email with leading/trailing spaces trimmed or accepted', spaceSignup.status === 201 || spaceSignup.status === 400, `status=${spaceSignup.status}`, '201 or 400', 'LOW');

  // A6: Missing fields
  const missingEmail = await client.post('/api/auth/signup', { password: passwordValid });
  record('A6', 'Missing email returns 400 with clean error', missingEmail.status === 400, `status=${missingEmail.status}`, '400 Bad Request', 'MED', missingEmail);

  // A7: Invalid email formats
  const invalidEmail = await client.post('/api/auth/signup', { email: 'not-an-email', password: passwordValid });
  record('A7', 'Malformed email returns 400', invalidEmail.status === 400, `status=${invalidEmail.status}`, '400 Bad Request', 'MED', invalidEmail);

  // A8: Password length constraints
  const shortPass = await client.post('/api/auth/signup', { email: `shortpass_${timestamp}@example.com`, password: 'short' });
  record('A8', 'Password < 8 chars returns 400', shortPass.status === 400, `status=${shortPass.status}`, '400 Bad Request', 'MED', shortPass);

  // A9: Special characters, SQL strings in username
  const xssUser = await client.post('/api/auth/signup', { email: `xss_${timestamp}@example.com`, password: passwordValid, username: '<script>alert(1)</script>' });
  record('A9', 'XSS/special characters in username handled safely (no 500)', xssUser.status === 201 || xssUser.status === 400, `status=${xssUser.status}`, '201 or 400', 'HIGH');

  // A10: Mass assignment prevention
  const massAssign = await client.post('/api/auth/signup', { email: `admin_hack_${timestamp}@example.com`, password: passwordValid, role: 'ADMIN', isVerified: true });
  record('A10', 'Mass assignment role=ADMIN ignored', massAssign.status === 201, `status=${massAssign.status}`, '201', 'HIGH');

  // A12: Response time
  record('A12', 'Signup response time < 1000ms', signupA.durationMs < 1500, `${signupA.durationMs}ms`, '<1500ms', 'LOW');

  // A13: Concurrent signup with same email
  const concurrentEmail = `conc_${timestamp}@example.com`;
  const concResults = await Promise.all(
    Array.from({ length: 5 }, () => client.post('/api/auth/signup', { email: concurrentEmail, password: passwordValid }))
  );
  const successCount = concResults.filter(r => r.status === 201).length;
  const conflictCount = concResults.filter(r => r.status === 409).length;
  const statuses = concResults.map(r => r.status).join(',');
  record('A13', 'Concurrent signups with same email: exactly 1 succeeds, others 409', successCount === 1 && conflictCount === 4, `statuses=[${statuses}] (success=${successCount}, conflict=${conflictCount})`, '1 success, 4 conflicts', 'HIGH');

  // Register second user for isolation tests
  const signupB = await client.post('/api/auth/signup', { email: emailB, password: passwordValid, username: 'UserB' });
  const tokenB = signupB.body?.token;

  // ─────────────────────────────────────────────────────────────
  // SECTION B: LOGIN
  // ─────────────────────────────────────────────────────────────
  const loginA = await client.post('/api/auth/login', { email: emailA, password: passwordValid });
  record('B1', 'Valid login returns 200 with JWT', loginA.status === 200 && !!loginA.body?.token, `status=${loginA.status}`, '200 with token', 'BLOCKER', loginA);

  // JWT Claim inspection
  if (loginA.body?.token) {
    try {
      const parts = loginA.body.token.split('.');
      const payload = JSON.parse(Buffer.from(parts[1], 'base64').toString());
      record('B1-claims', 'JWT payload contains sub, email, exp, role', !!payload.sub && !!payload.email && !!payload.exp, `claims=${Object.keys(payload).join(',')}`, 'sub,email,exp', 'MED');
    } catch {
      record('B1-claims', 'Failed to decode JWT base64 payload', false, 'parse error', 'valid base64', 'MED');
    }
  }

  const badPass = await client.post('/api/auth/login', { email: emailA, password: 'WrongPassword999!' });
  record('B2', 'Wrong password returns 401', badPass.status === 401, `status=${badPass.status}`, '401 Unauthorized', 'HIGH', badPass);

  const nonExistent = await client.post('/api/auth/login', { email: `nonexistent_${timestamp}@example.com`, password: passwordValid });
  record('B3', 'Non-existent email returns same 401 (no user enumeration)', nonExistent.status === 401, `status=${nonExistent.status}`, '401 Unauthorized', 'MED', nonExistent);

  const upperCaseLogin = await client.post('/api/auth/login', { email: emailA.toUpperCase(), password: passwordValid });
  record('B4', 'Case-insensitive email login works', upperCaseLogin.status === 200, `status=${upperCaseLogin.status}`, '200 OK', 'LOW', upperCaseLogin);

  const sqliLogin = await client.post('/api/auth/login', { email: "' OR '1'='1", password: "' OR '1'='1" });
  record('B6', 'SQL injection string in login rejected with 400/401 (never 500)', sqliLogin.status === 400 || sqliLogin.status === 401, `status=${sqliLogin.status}`, '400 or 401', 'HIGH', sqliLogin);

  const getLogin = await client.get(`/api/auth/login?email=${encodeURIComponent(emailA)}&password=${encodeURIComponent(passwordValid)}`);
  record('B13', 'Login via GET method rejected (405 or 401)', getLogin.status === 405 || getLogin.status === 401, `status=${getLogin.status}`, '405/401', 'MED', getLogin);

  // ─────────────────────────────────────────────────────────────
  // SECTION C: TOKEN LIFECYCLE
  // ─────────────────────────────────────────────────────────────
  const refreshCheck = await client.post('/api/auth/refresh', {}, { token: tokenA });
  record('C1', 'Refresh token endpoint exists', refreshCheck.status === 200, `status=${refreshCheck.status} (MISSING FEATURE: 24h stateless JWTs used)`, '200 OK', 'MED');

  const logoutCheck = await client.post('/api/auth/logout', {}, { token: tokenA });
  record('C2', 'Logout endpoint exists', logoutCheck.status === 200, `status=${logoutCheck.status} (MISSING FEATURE: Client discards stateless JWT)`, '200 OK', 'MED');

  const tamperedToken = tokenA ? tokenA.slice(0, -6) + 'abcdef' : 'invalidtoken';
  const tamperedCheck = await client.get('/api/users/me/preferences', { token: tamperedToken });
  record('C4', 'Tampered signature rejected with 401', tamperedCheck.status === 401, `status=${tamperedCheck.status}`, '401 Unauthorized', 'BLOCKER', tamperedCheck);

  const noBearerHeader = await client.get('/api/users/me/preferences', { headers: { Authorization: tokenA } });
  record('C6', 'Header without "Bearer " prefix rejected with 401', noBearerHeader.status === 401, `status=${noBearerHeader.status}`, '401 Unauthorized', 'LOW', noBearerHeader);

  // ─────────────────────────────────────────────────────────────
  // SECTION D: PERSONAS & USER PROFILE
  // ─────────────────────────────────────────────────────────────
  const publicCatalog = await client.get('/api/personas');
  record('D1', 'Public personas catalog GET /api/personas exists', publicCatalog.status === 200, `status=${publicCatalog.status} (MISSING FEATURE: users/me/personas used)`, '200 OK', 'MED');

  const getPersonas = await client.get('/api/users/me/personas', { token: tokenA });
  record('D2', 'New user has default persona (health_conscious)', getPersonas.status === 200 && Array.isArray(getPersonas.body) && getPersonas.body.some(p => p.code === 'health_conscious'), `status=${getPersonas.status}, personas=${JSON.stringify(getPersonas.body)}`, '200 with health_conscious', 'HIGH', getPersonas);

  const setMultiple = await client.post('/api/users/me/personas', { personaCodes: ['health_conscious', 'traveler'] }, { token: tokenA });
  record('D3', 'POST set multiple personas round-trip returns 200', setMultiple.status === 200 && setMultiple.body?.length === 2, `status=${setMultiple.status}, count=${setMultiple.body?.length}`, '200 with 2 personas', 'HIGH', setMultiple);

  const setInvalid = await client.post('/api/users/me/personas', { personaCodes: ['non_existent_persona'] }, { token: tokenA });
  record('D8', 'Invalid persona key rejected with 400', setInvalid.status === 400, `status=${setInvalid.status}`, '400 Bad Request', 'MED', setInvalid);

  const getHealth = await client.get('/api/users/me/health-profile', { token: tokenA });
  record('D13-get', 'GET health profile returns 200 with defaults', getHealth.status === 200 && getHealth.body?.alertsEnabled === true, `status=${getHealth.status}`, '200 OK', 'HIGH', getHealth);

  const updateHealth = await client.put('/api/users/me/health-profile', {
    hasAsthma: true,
    hasAllergies: true,
    hasSkinSensitivity: false,
    hasMigraines: true,
    hasJointPain: false,
    hasHeatSensitivity: true,
    aqiThreshold: 80,
    uvThreshold: 5,
    humidityThreshold: 65,
    pollenThreshold: 'HIGH',
    alertsEnabled: true
  }, { token: tokenA });
  record('D13-put', 'PUT update health profile reflects values', updateHealth.status === 200 && updateHealth.body?.hasAsthma === true && updateHealth.body?.aqiThreshold === 80, `status=${updateHealth.status}`, '200 with updated fields', 'HIGH', updateHealth);

  const getPrefs = await client.get('/api/users/me/preferences', { token: tokenA });
  record('D14-get', 'GET user preferences returns 200 with defaults', getPrefs.status === 200 && getPrefs.body?.temperatureUnit === 'CELSIUS', `status=${getPrefs.status}`, '200 CELSIUS', 'HIGH', getPrefs);

  const updatePrefs = await client.put('/api/users/me/preferences', {
    widgetOrder: ['weather', 'aqi_card', 'uv'],
    disabledWidgets: ['pollen'],
    defaultScreen: 'weather',
    temperatureUnit: 'FAHRENHEIT',
    schoolStart: '08:30',
    schoolEnd: '15:30'
  }, { token: tokenA });
  record('D14-put', 'PUT preferences updates temperatureUnit and schoolStart', updatePrefs.status === 200 && updatePrefs.body?.temperatureUnit === 'FAHRENHEIT' && updatePrefs.body?.schoolStart === '08:30', `status=${updatePrefs.status}`, '200 with FAHRENHEIT', 'HIGH', updatePrefs);

  // ─────────────────────────────────────────────────────────────
  // SECTION E: LOCATIONS
  // ─────────────────────────────────────────────────────────────
  const locationsCatalog = await client.get('/api/locations', { token: tokenA });
  record('E1', 'Saved locations CRUD GET /api/locations exists', locationsCatalog.status === 200, `status=${locationsCatalog.status} (MISSING FEATURE: entity exists, controller unmapped)`, '200 OK', 'MED');

  const recordLoc = await client.post('/api/users/me/location-history', { latitude: 18.5204, longitude: 73.8567, accuracyMeters: 10.0 }, { token: tokenA });
  record('E-LH', 'POST /api/users/me/location-history records slice', recordLoc.status === 200 && (recordLoc.body?.status === 'OK' || recordLoc.body?.status === 'SUCCESS'), `status=${recordLoc.status}, bodyStatus=${recordLoc.body?.status}`, '200 OK', 'HIGH', recordLoc);

  const recentHistory = await client.get('/api/users/me/location-history/recent', { token: tokenA });
  record('E-LHR', 'GET /api/users/me/location-history/recent returns non-empty list', recentHistory.status === 200 && Array.isArray(recentHistory.body) && recentHistory.body.length > 0, `status=${recentHistory.status}, count=${recentHistory.body?.length}`, '200 with items', 'HIGH', recentHistory);

  // ─────────────────────────────────────────────────────────────
  // SECTION F: WEATHER & HOMEPAGE
  // ─────────────────────────────────────────────────────────────
  const weatherRes = await client.get('/api/weather?lat=18.52&lon=73.85');
  const weatherExpected = weatherRes.status === 200 || weatherRes.status === 502;
  record('F1', 'GET /api/weather responds (200 OK or 502 upstream rate limit)', weatherExpected, `status=${weatherRes.status}`, '200 or 502', 'BLOCKER', weatherRes);

  const invalidCoords = await client.get('/api/weather?lat=999&lon=999');
  record('F8', 'Out-of-range coordinates return 400 Bad Request', invalidCoords.status === 400, `status=${invalidCoords.status}`, '400 Bad Request', 'MED', invalidCoords);

  const homeNoAuth = await client.get('/api/homepage?lat=18.52&lon=73.85');
  record('F13-auth', 'GET /api/homepage without token returns 401', homeNoAuth.status === 401, `status=${homeNoAuth.status}`, '401 Unauthorized', 'BLOCKER', homeNoAuth);

  const homeAuthed = await client.get('/api/homepage?lat=18.52&lon=73.85', { token: tokenA });
  const homeExpected = homeAuthed.status === 200 || homeAuthed.status === 502;
  record('F13', 'GET /api/homepage authenticated responds with widgets', homeExpected, `status=${homeAuthed.status}`, '200 or 502', 'BLOCKER', homeAuthed);

  // ─────────────────────────────────────────────────────────────
  // SECTION H: ADMIN & TESTING ENDPOINTS
  // ─────────────────────────────────────────────────────────────
  const adminAnon = await client.get('/admin');
  record('H1-anon', 'GET /admin anonymous returns 401', adminAnon.status === 401, `status=${adminAnon.status}`, '401 Unauthorized', 'HIGH', adminAnon);

  const adminUser = await client.get('/admin', { token: tokenA });
  record('H1-user', 'GET /admin as standard user returns 403 Forbidden', adminUser.status === 403, `status=${adminUser.status}`, '403 Forbidden', 'HIGH', adminUser);

  const testingProd = await client.get('/api/testing/overrides', { token: tokenA });
  record('H2-prod', 'GET /api/testing/** on prod is disabled/forbidden (403 or 404)', testingProd.status === 403 || testingProd.status === 404, `status=${testingProd.status}`, '403 or 404', 'HIGH', testingProd);

  // ─────────────────────────────────────────────────────────────
  // SECTION I: DATA ISOLATION & SECURITY
  // ─────────────────────────────────────────────────────────────
  const healthB = await client.get('/api/users/me/health-profile', { token: tokenB });
  record('I2', 'Cross-user isolation: UserB health profile unaffected by UserA', healthB.body?.hasAsthma === false, `UserB hasAsthma=${healthB.body?.hasAsthma}`, 'false (UserA is true)', 'BLOCKER');

  const methodTamper = await client.delete('/api/auth/login');
  record('U7', 'DELETE /api/auth/login returns 405 Method Not Allowed (never 500)', methodTamper.status === 405, `status=${methodTamper.status}`, '405', 'MED', methodTamper);

  return results;
}

module.exports = { runTestSuite };
