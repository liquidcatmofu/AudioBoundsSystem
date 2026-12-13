import {createServer} from 'node:http';
import {once} from 'node:events';

function toneWav(seconds = 6) {
  const rate = 24000, samples = rate * seconds, bytes = samples * 2;
  const wav = Buffer.alloc(44 + bytes);
  wav.write('RIFF', 0); wav.writeUInt32LE(36 + bytes, 4); wav.write('WAVEfmt ', 8);
  wav.writeUInt32LE(16, 16); wav.writeUInt16LE(1, 20); wav.writeUInt16LE(1, 22);
  wav.writeUInt32LE(rate, 24); wav.writeUInt32LE(rate * 2, 28); wav.writeUInt16LE(2, 32);
  wav.writeUInt16LE(16, 34); wav.write('data', 36); wav.writeUInt32LE(bytes, 40);
  for (let index = 0; index < samples; index++) {
    wav.writeInt16LE(Math.round(4095 * Math.sin(2 * Math.PI * 440 * index / rate)), 44 + index * 2);
  }
  return wav;
}

export async function startFixedProvider() {
  const wav = toneWav();
  const requests = [];
  const withheld = new Set();
  const service = createServer(async (request, response) => {
    response.on('error', () => response.destroy());
    function reply(status, body, type = 'application/json') {
      response.writeHead(status, {'Content-Type':type, 'Content-Length':Buffer.byteLength(body)});
      response.end(body);
    }
    try {
      const url = new URL(request.url, 'http://localhost');
      const speaker = url.searchParams.get('speaker');
      if (request.method === 'GET' && url.pathname === '/version') return reply(200, '"fixture"');
      if (request.method === 'GET' && url.pathname === '/speakers') {
        return reply(200, '[{"name":"Fixture","styles":[{"id":1,"name":"Normal"}]}]');
      }
      if (request.method === 'POST' && speaker === '1' && url.pathname === '/audio_query') {
        const text = url.searchParams.get('text');
        requests.push({kind:'query', speaker, text});
        if (text === 'provider error') return reply(503, '{"error":"provider diagnostic sentinel"}');
        if (text === 'provider timeout') {
          withheld.add(response);
          response.once('close', () => withheld.delete(response));
          return; // Let the real Provider's 30 s read deadline expire.
        }
        return reply(200, '{"speedScale":1}');
      }
      if (request.method === 'POST' && speaker === '1' && url.pathname === '/synthesis') {
        let body = '';
        for await (const chunk of request) {
          body += chunk;
          if (body.length > 4096) return reply(413, '{}');
        }
        requests.push({kind:'synthesis', speaker, speedScale:JSON.parse(body).speedScale});
        return reply(200, JSON.parse(body).speedScale === 1.5 ? toneWav(4) : wav, 'audio/wav');
      }
      reply(404, '{}');
    } catch {
      if (!response.headersSent) reply(400, '{}');
      else response.destroy();
    }
  });
  service.listen(0, '127.0.0.1');
  await once(service, 'listening');
  const origin = `http://127.0.0.1:${service.address().port}`;
  return {
    requests,
    config: `[engines]\nvoicevox = "${origin}"\n` +
      ['coeiroink','aivisspeech','sharevox','lmroid'].map(id=>`${id} = "${origin}/disabled"\n`).join(''),
    async close() {
      for (const response of withheld) response.destroy();
      await new Promise((resolve, reject) => {
        service.close(error => error ? reject(error) : resolve());
        service.closeAllConnections();
      });
    },
  };
}
