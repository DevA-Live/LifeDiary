import { defineConfig } from 'vite';
import react from '@vitejs/plugin-react';
import tailwind from '@tailwindcss/vite';
import { readFileSync } from 'node:fs';
import { resolve } from 'node:path';
import { X509Certificate } from 'node:crypto';
import { Agent } from 'node:https';
const run = process.env.LD_QA_RUN_DIRECTORY;
let transport = {};
if (run) {
  const properties = Object.fromEntries(readFileSync(resolve(run, 'control.properties'), 'utf8').split(/\r?\n/).filter(x => x.includes('=')).map(x => { const i=x.indexOf('='); return [x.slice(0,i),x.slice(i+1)]; }));
  const { port } = JSON.parse(readFileSync(resolve(run, 'runtime.json'), 'utf8'));
  if (!Number.isInteger(port) || port < 1 || port > 65535) throw new Error('Invalid QA port');
  transport = {
    https: { pfx: readFileSync(resolve(run,'tls.p12')), passphrase: properties.storePassword },
    proxy: { '/api': { target: 'https://127.0.0.1:'+port, changeOrigin: false, secure: true,
      agent: new Agent({ ca: new X509Certificate(readFileSync(resolve(run,'tls.cer'))).toString(), rejectUnauthorized: true }) } }
  };
}
export default defineConfig({plugins:[react(),tailwind()],server:{host:'localhost',port:5173,strictPort:true,...transport}});

