// Sends more questions than a key may ask and counts what comes back (docs/decisions.md, Task 45).
//   k6 run -e API=http://localhost:8080 -e KEY=rk_... load-tests/rate-limit.js
// With a public key also -e ORIGIN=<one of its websites>. RATE is questions a second, SECONDS how long.
// Answered questions cost money: use an API without a working model key, or keep the limits low.
import http from 'k6/http';
import { Counter } from 'k6/metrics';

const rate = Number(__ENV.RATE || 20);
const seconds = Number(__ENV.SECONDS || 60);
const allowed = new Counter('questions_allowed');
const refused = new Counter('questions_refused');
const other = new Counter('questions_other');
const noWait = new Counter('refused_without_retry_after');

export const options = {
  scenarios: {
    burst: {
      executor: 'constant-arrival-rate',
      rate,
      duration: `${seconds}s`,
      preAllocatedVUs: Math.min(rate * 2, 400),
    },
  },
  thresholds: { questions_other: ['count==0'], refused_without_retry_after: ['count==0'] },
};

export default function () {
  const headers = { Authorization: `Bearer ${__ENV.KEY}`, 'Content-Type': 'application/json' };
  if (__ENV.ORIGIN) headers.Origin = __ENV.ORIGIN;
  const response = http.post(`${__ENV.API}/v1/chat`, JSON.stringify({ question: 'What is a pod?' }), { headers });
  if (response.status === 200) allowed.add(1);
  else if (response.status === 429) refused.add(1);
  else other.add(1);
  if (response.status === 429 && !(Number(response.headers['Retry-After']) > 0)) noWait.add(1);
}
