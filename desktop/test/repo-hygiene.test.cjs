const {test}=require('node:test');
const assert=require('node:assert/strict');
const fs=require('node:fs');
const path=require('node:path');

const desktopDir=path.resolve(__dirname,'..');
const repoRoot=path.resolve(desktopDir,'..');

function walkFiles(dir,exts){
  const out=[];
  for(const entry of fs.readdirSync(dir,{withFileTypes:true})){
    const full=path.join(dir,entry.name);
    if(entry.isDirectory()){
      out.push(...walkFiles(full,exts));
    }else if(exts.some(ext=>entry.name.endsWith(ext))){
      out.push(full);
    }
  }
  return out;
}

test('desktop/package.json 依赖保持白名单不擅自膨胀',()=>{
  const pkg=JSON.parse(fs.readFileSync(path.join(desktopDir,'package.json'),'utf8'));
  const deps=Object.keys(pkg.dependencies||{}).sort();
  assert.deepEqual(deps,['lucide-react','react','react-dom','react-markdown','remark-gfm']);
});

test('Electron 主进程启用隔离沙箱与导航/权限默认拒绝',()=>{
  const mainCjs=fs.readFileSync(path.join(desktopDir,'electron/main.cjs'),'utf8');
  assert.match(mainCjs,/contextIsolation\s*:\s*true/);
  assert.match(mainCjs,/nodeIntegration\s*:\s*false/);
  assert.match(mainCjs,/sandbox\s*:\s*true/);
  assert.match(mainCjs,/setWindowOpenHandler\(\s*\(\s*\)\s*=>\s*\(\s*\{\s*action\s*:\s*['"]deny['"]\s*\}\s*\)\s*\)/);
  assert.match(mainCjs,/setPermissionRequestHandler\(\s*\([^)]*\)\s*=>\s*callback\(\s*false\s*\)\s*\)/);
});

test('桌面端包路径与 pom.xml 版本及 DesktopMain 入口一致',()=>{
  const pom=fs.readFileSync(path.join(repoRoot,'pom.xml'),'utf8');
  const versionMatch=pom.match(/<artifactId>xhlcli<\/artifactId>\s*<version>([^<]+)<\/version>/);
  assert.ok(versionMatch,'pom.xml 必须包含 xhlcli 版本号');
  const version=versionMatch[1].trim();
  const mainCjs=fs.readFileSync(path.join(desktopDir,'electron/main.cjs'),'utf8');
  assert.ok(mainCjs.includes(`xhlcli-${version}.jar`),`main.cjs 应引用 xhlcli-${version}.jar`);
  assert.ok(mainCjs.includes('com.xhlcli.desktop.DesktopMain'));
  const pkg=JSON.parse(fs.readFileSync(path.join(desktopDir,'package.json'),'utf8'));
  assert.equal(pkg.build?.mac?.icon,'build/icon.icns');
  assert.ok(fs.existsSync(path.join(desktopDir,'build/icon.icns')));
  assert.ok(fs.existsSync(path.join(desktopDir,'build/icon.png')));
});

test('桌面端源码不引入绕过底层安全边界的完整访问开关',()=>{
  const files=[
    ...walkFiles(path.join(desktopDir,'src'),['.jsx','.mjs','.js']),
    ...walkFiles(path.join(desktopDir,'electron'),['.cjs','.js','.mjs']),
  ];
  for(const file of files){
    const text=fs.readFileSync(file,'utf8');
    assert.doesNotMatch(text,/full[-_ ]?access|dangerouslySkipPermissions|bypass[-_ ]?all/i,file);
  }
});

test('桌面端纯图标按钮必须提供 aria-label 或 title 无障碍名称',()=>{
  const files=walkFiles(path.join(desktopDir,'src'),['.jsx']);
  const missing=[];
  for(const file of files){
    const text=fs.readFileSync(file,'utf8');
    for(const match of text.matchAll(/<button\b([^>]*)>([\s\S]*?)<\/button>/g)){
      const attrs=match[1],body=match[2];
      const hasTextSpan=/<span\b[^>]*>[^<]+<\/span>/.test(body);
      const plainText=body.replace(/<[^>]+>/g,'').replace(/\{[^}]+\}/g,'').trim();
      if(!hasTextSpan&&!plainText&&body.includes('<')&&!/\baria-label\s*=|\btitle\s*=/.test(attrs)){
        missing.push(`${path.relative(desktopDir,file)}: ${match[0].slice(0,80)}`);
      }
    }
  }
  assert.deepEqual(missing,[]);
});
