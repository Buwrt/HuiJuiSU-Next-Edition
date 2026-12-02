#!/usr/bin/env python3
"""Host-only parser tests for the helper actually selected by CMake."""
import subprocess
import sys
import unittest
from pathlib import Path

binary=str(Path(sys.argv.pop(1)).resolve())
class ParserTests(unittest.TestCase):
    def run_helper(self,*args):
        return subprocess.run([binary,*args],capture_output=True,text=True,timeout=3,check=False)
    def invalid(self,*args):
        result=self.run_helper(*args)
        self.assertEqual(result.returncode,64,result.stderr)
        self.assertEqual(result.stdout,"")
        self.assertNotIn("HUI_ROOT_ERROR",result.stderr) # rejected before opening a device
    def test_help(self):
        result=self.run_helper("--help")
        self.assertEqual(result.returncode,0)
        self.assertIn("development helper",result.stdout)
    def test_unknown_or_wrong_arity(self):
        for args in ((),("--unknown",),("--info","extra"),("--exec","1","--"),("--bootstrap","10000","1"),
                     ("--get-policy","10000","1","extra"),("--set-policy","10000","1"),
                     ("--exec","1","separator","/bin/true"),("--exec","1","--","")):
            with self.subTest(args=args): self.invalid(*args)
    def test_uid_bounds(self):
        for uid in ("","0","9999","-1","+10000","2147483648","10000x","10000\n"," 10000","9"*500):
            with self.subTest(uid=uid): self.invalid("--get-policy",uid,"1")
    def test_epoch_bounds(self):
        for epoch in ("","0","-1","+1","18446744073709551616","1x","1\n"," 1","9"*500):
            with self.subTest(epoch=epoch): self.invalid("--exec",epoch,"--","/bin/true")
    def test_policy_boolean(self):
        for allowed in ("","2","-1","+1","yes","true","1x","1\n","9"*500):
            with self.subTest(allowed=allowed): self.invalid("--set-policy","10000",allowed,"1")
    def test_signer_bounds(self):
        for signer in ("","0"*64,"0"*63,"1"*65,"g"*64,"1"*63+"\n"):
            with self.subTest(signer=signer): self.invalid("--bootstrap","10000","1",signer)
if __name__=="__main__": unittest.main()
