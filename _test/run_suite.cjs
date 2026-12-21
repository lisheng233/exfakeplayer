// Ex Fake Player CI suite runner.
// usage: node _test/run_suite.cjs [--timeout ms] <script.exfp> [more scripts...]
// Env: RCON_HOST (127.0.0.1), RCON_PORT (25575), RCON_PASS (efptest), EFP_SUITE_TIMEOUT (600000)
//
// Runs scripts sequentially via RCON (`efp script run <file> --json`), polls each
// results/<runId>.json until a terminal state, prints failures with script line numbers,
// writes suite_<ts>.json and exits non-zero if any script did not COMPLETE with 0 failures.
const net = require('net');
const fs = require('fs');
const path = require('path');

const host = process.env.RCON_HOST || '127.0.0.1';
const port = parseInt(process.env.RCON_PORT || '25575', 10);
const pass = process.env.RCON_PASS || 'efptest';
const TERMINAL = new Set(['COMPLETED', 'FAILED', 'STOPPED', 'SKIPPED', 'TIMEOUT']);

let timeoutMs = parseInt(process.env.EFP_SUITE_TIMEOUT || '600000', 10);
const scripts = [];
const argv = process.argv.slice(2);
for (let i = 0; i < argv.length; i++) {
    if (argv[i] === '--timeout') {
        timeoutMs = parseInt(argv[++i], 10);
        continue;
    }
    scripts.push(argv[i]);
}
if (scripts.length === 0) {
    console.error('usage: node _test/run_suite.cjs [--timeout ms] <script.exfp> [more scripts...]');
    process.exit(2);
}

function sleep(ms) {
    return new Promise((resolve) => setTimeout(resolve, ms));
}

function connectRcon() {
    return new Promise((resolve, reject) => {
        const socket = net.connect(port, host);
        let buffer = Buffer.alloc(0);
        let nextId = 1;
        const pending = new Map();
        let settled = false;

        socket.on('error', (e) => {
            if (!settled) {
                settled = true;
                reject(e);
            }
        });

        socket.on('data', (chunk) => {
            buffer = Buffer.concat([buffer, chunk]);
            while (buffer.length >= 4) {
                const len = buffer.readInt32LE(0);
                if (buffer.length < 4 + len) break;
                const packet = buffer.subarray(4, 4 + len);
                buffer = buffer.subarray(4 + len);
                const id = packet.readInt32LE(0);
                const body = packet.subarray(8, Math.max(8, packet.length - 2)).toString('utf8');
                if (id === -1) {
                    console.error('[suite] rcon auth failed');
                    process.exit(3);
                }
                const handler = pending.get(id);
                if (handler) {
                    pending.delete(id);
                    handler(body);
                }
            }
        });

        function sendRaw(id, type, body) {
            const payload = Buffer.from(body, 'utf8');
            const buf = Buffer.alloc(14 + payload.length);
            buf.writeInt32LE(10 + payload.length, 0);
            buf.writeInt32LE(id, 4);
            buf.writeInt32LE(type, 8);
            payload.copy(buf, 12);
            socket.write(buf);
        }

        function send(cmd) {
            return new Promise((res, rej) => {
                const id = nextId++;
                pending.set(id, res);
                sendRaw(id, 2, cmd);
                setTimeout(() => {
                    if (pending.delete(id)) {
                        rej(new Error('rcon timeout: ' + cmd));
                    }
                }, 60000);
            });
        }

        socket.on('connect', async () => {
            try {
                const authId = nextId++;
                await new Promise((res, rej) => {
                    pending.set(authId, res);
                    sendRaw(authId, 3, pass);
                    setTimeout(() => {
                        if (pending.delete(authId)) {
                            rej(new Error('rcon auth timeout'));
                        }
                    }, 15000);
                });
                settled = true;
                resolve({ send, close: () => socket.end() });
            } catch (e) {
                if (!settled) {
                    settled = true;
                    reject(e);
                }
            }
        });
    });
}

function parseAck(text) {
    const line = String(text || '')
        .split(/\r?\n/)
        .map((l) => l.trim())
        .find((l) => l.startsWith('{'));
    if (!line) {
        throw new Error('no JSON in ack: ' + text);
    }
    const ack = JSON.parse(line);
    if (!ack.runId || !ack.json) {
        throw new Error('ack missing runId/json: ' + line);
    }
    return ack;
}

(async () => {
    const client = await connectRcon();
    const results = [];
    let allOk = true;

    for (const script of scripts) {
        let ack;
        try {
            const text = await client.send(`efp script run ${script} --json`);
            ack = parseAck(text);
        } catch (e) {
            console.error(`FAIL ${script}: bad launch ack (${e.message})`);
            results.push({ script, ok: false, state: 'ACK_ERROR', error: e.message });
            allOk = false;
            continue;
        }

        const deadline = Date.now() + timeoutMs;
        let result = null;
        while (Date.now() < deadline) {
            try {
                const data = JSON.parse(fs.readFileSync(ack.json, 'utf8'));
                if (data.runId === ack.runId && TERMINAL.has(data.state)) {
                    result = data;
                    break;
                }
            } catch (e) {
                // file may not be final yet
            }
            await sleep(500);
        }

        if (!result) {
            console.error(`FAIL ${script}: timed out waiting for ${ack.json}`);
            results.push({ script, runId: ack.runId, ok: false, state: 'MISSING', json: ack.json });
            allOk = false;
            continue;
        }

        const skipped = result.state === 'SKIPPED';
        const ok = result.state === 'COMPLETED' && (result.failures | 0) === 0;
        const failedCases = (result.cases || []).filter((c) => c.status === 'FAILED');
        console.log(`${skipped ? 'SKIP' : ok ? 'PASS' : 'FAIL'} ${script} ${result.state}`
            + ` successes=${result.successes} failures=${result.failures} ${result.durationMs}ms`
            + (skipped ? ` (${result.reason})` : ''));
        for (const c of failedCases.slice(0, 8)) {
            console.log(`  line ${c.line}: ${c.name} -> ${c.message}`);
            if (c.actual !== undefined || c.expected !== undefined) {
                console.log(`    actual=${c.actual} expected=${c.expected}`
                    + (c.op ? ` op=${c.op}` : ''));
            }
        }
        if (failedCases.length > 8) {
            console.log(`  ... ${failedCases.length - 8} more failed case(s) in ${ack.json}`);
        }
        if (!ok && !skipped) {
            allOk = false;
        }
        results.push({
            script,
            runId: result.runId,
            state: result.state,
            successes: result.successes,
            failures: result.failures,
            ok,
            skipped,
            json: ack.json,
            xml: ack.xml,
        });
    }

    client.close();

    try {
        const dir = results[0] && results[0].json ? path.dirname(results[0].json) : process.cwd();
        const suitePath = path.join(dir, 'suite_' + Date.now() + '.json');
        fs.writeFileSync(suitePath, JSON.stringify({
            ok: allOk,
            finishedAt: new Date().toISOString(),
            scripts: results,
        }, null, 2));
        console.log(`suite json: ${suitePath}`);
    } catch (e) {
        console.warn('[suite] could not write suite json:', e.message);
    }

    process.exit(allOk ? 0 : 1);
})().catch((e) => {
    console.error('[suite] error:', e);
    process.exit(2);
});
