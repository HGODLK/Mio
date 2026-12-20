import {build} from 'esbuild';
import {existsSync,cpSync, mkdirSync, readFileSync, readdirSync, writeFileSync, rmSync} from 'node:fs';
const out='../app/build/generated/officeAssets/office';
rmSync(out,{recursive:true,force:true});
mkdirSync(out,{recursive:true});
cpSync('index.html',out+'/index.html');
const lib='node_modules/@silurus/ooxml';
cpSync(lib+'/dist',out+'/engine',{recursive:true,filter:p=>!p.endsWith('/types')&&!p.endsWith('pptx_parser_bg.wasm')});
cpSync(lib+'/THIRD_PARTY_NOTICES.md',out+'/notices.txt');
await build({stdin:{contents:"export {createPptxViewer} from 'pptx-vanilla-viewer'",resolveDir:process.cwd()},
  platform:'browser',format:'esm',target:'chrome110',outfile:out+'/slides.js',bundle:true,minify:true,
  define:{'process.env.NODE_ENV':'"production"'}});
const notices=[];
for(const [path,info] of Object.entries(JSON.parse(readFileSync('package-lock.json')).packages)){
  if(!path || !existsSync(path))continue;
  const name=readdirSync(path,{withFileTypes:true,recursive:false,encoding:'utf8',throwIfNoEntry:false}).find(f=>f.isFile()&&/^licen[cs]e(\.|$)/i.test(f.name));
  notices.push(path+' '+info.version+' '+info.license+(name?'\n'+readFileSync(path+'/'+name.name,'utf8'):''));
}
writeFileSync(out+'/licenses.txt',notices.join('\n'));
