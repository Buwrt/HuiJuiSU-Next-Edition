#!/usr/bin/env python3
"""Boot HUI's own development module and helper in isolated ARM64 QEMU.
Credential success uses lsm=capability. A second boot retains default SELinux
and verifies that this development backend refuses unsupported confinement.
Neither boot is an Android userspace or boot-image installation test.
"""
import argparse
import gzip
import hashlib
import json
import re
import stat
import subprocess
import time
from pathlib import Path

repo=Path(__file__).resolve().parents[2]
parser=argparse.ArgumentParser(description=__doc__)
parser.add_argument('--module',type=Path,required=True)
parser.add_argument('--kernel',type=Path,required=True)
parser.add_argument('--helper',type=Path)
parser.add_argument('--config',type=Path,required=True)
parser.add_argument('--symvers',type=Path,required=True)
parser.add_argument('--out',type=Path,required=True)
parser.add_argument('--mode',choices=['credentials','selinux-denial'],required=True)
args=parser.parse_args()
args.out.mkdir(parents=True,exist_ok=True)
init=args.out/'init'
source=Path(__file__).with_name('hui_root_init.c')
subprocess.run(['aarch64-linux-gnu-gcc','-static','-pthread','-O2','-Wall','-Wextra',
                '-Werror','-o',str(init),str(source)],check=True)
entries=[
    ('dev',b'',stat.S_IFDIR|0o755,0,0),
    ('proc',b'',stat.S_IFDIR|0o755,0,0),
    ('sys',b'',stat.S_IFDIR|0o755,0,0),
    ('dev/console',b'',stat.S_IFCHR|0o600,5,1),
    ('init',init.read_bytes(),stat.S_IFREG|0o755,0,0),
    ('hui.ko',args.module.read_bytes(),stat.S_IFREG|0o644,0,0),
]
if args.helper:entries.append(('hui_su',args.helper.read_bytes(),stat.S_IFREG|0o755,0,0))
if args.mode=='selinux-denial':entries.append(('expect-selinux',b'',stat.S_IFREG|0o644,0,0))
data=bytearray()
for ino,(name,content,mode,major,minor) in enumerate(entries+[('TRAILER!!!',b'',0,0,0)],1):
    encoded=name.encode()+b'\0'
    values=[ino,mode,0,0,1,0,len(content),0,0,major,minor,len(encoded),0]
    data.extend(b'070701'+''.join('%08x'%v for v in values).encode()+encoded)
    data.extend(b'\0'*(-len(data)%4))
    data.extend(content)
    data.extend(b'\0'*(-len(data)%4))
initramfs=args.out/'initramfs.cpio.gz'
initramfs.write_bytes(gzip.compress(bytes(data),mtime=0))
kernel=args.kernel
if kernel.suffix=='.gz':
    kernel=args.out/'Image'
    kernel.write_bytes(gzip.decompress(args.kernel.read_bytes()))
cmdline='console=ttyAMA0 earlycon=pl011,0x09000000 rdinit=/init panic=-1 nokaslr loglevel=3'
if args.mode=='credentials':cmdline+=' lsm=capability'
cmd=['qemu-system-aarch64','-machine','virt,gic-version=3','-cpu','max',
     '-smp','2','-m','1024','-nographic','-monitor','none','-nic','none',
     '-no-reboot','-kernel',str(kernel),'-initrd',str(initramfs),'-append',cmdline]
(args.out/'command.json').write_text(json.dumps(cmd,indent=2)+'\n')
start=time.monotonic()
with (args.out/'console.log').open('w') as log:
    try:code=subprocess.run(cmd,stdout=log,stderr=subprocess.STDOUT,timeout=120).returncode
    except subprocess.TimeoutExpired:code=124
console=(args.out/'console.log').read_text(errors='replace')
faults=[l for l in console.splitlines() if re.search(
    r'BUG:|Oops:|Kernel panic|CFI failure|CFI check failed|Unable to handle kernel|WARNING: CPU:',l)]
tests=[l for l in console.splitlines() if l.startswith('HUI_ROOT_TEST ')]
resultline=next((l for l in console.splitlines() if l.startswith('HUI_ROOT_RESULT ')),'')
sha=lambda p:hashlib.sha256(Path(p).read_bytes()).hexdigest()
sources=[source,repo/'core/root/uapi/hui_root.h',repo/'kernel/src/hui_main.c',
         repo/'kernel/src/hui_root.c',repo/'kernel/src/hui_root.h',repo/'kernel/src/Makefile']
report={
    'schema':1,'mode':args.mode,'environment':'QEMU TCG virt ARM64 Linux initramfs',
    'android_userspace_verified':False,'physical_device_verified':False,
    'boot_image_patch_flash_verified':False,'external_su_present':False,
    'kernel_sha256':sha(kernel),'module_sha256':sha(args.module),
    'helper_sha256':sha(args.helper) if args.helper else None,
    'kernel_config_sha256':sha(args.config),'symvers_sha256':sha(args.symvers),
    'source_sha256':{str(p.relative_to(repo)):sha(p) for p in sources},
    'kernel_security_config':{l.split('=',1)[0]:l.split('=',1)[1]
                             for l in args.config.read_text().splitlines()
                             if l.startswith(('CONFIG_CFI','CONFIG_MODULE_SIG','CONFIG_SECURITY_SELINUX','CONFIG_SECCOMP'))},
    'qemu_version':subprocess.check_output(['qemu-system-aarch64','--version'],text=True).splitlines()[0],
    'command':cmd,'returncode':code,'elapsed_seconds':round(time.monotonic()-start,3),
    'test_count':len(tests),'pass_count':sum(' PASS ' in t for t in tests),
    'tests':tests,'result':resultline,'kernel_faults':faults,
    'passed':bool(resultline and 'failures=0 ' in resultline and code==0 and not faults),
}
(args.out/'result.json').write_text(json.dumps(report,indent=2)+'\n')
print(json.dumps({k:report[k] for k in ['mode','passed','test_count','pass_count','result','elapsed_seconds','kernel_faults']},indent=2))
for l in tests:
    if ' FAIL ' in l:print(l)
if not report['passed']:print('\n'.join(console.splitlines()[-90:]))
raise SystemExit(0 if report['passed'] else 1)
