"""load_personal 시험 — H2(Oracle 모드)에 공용 ICAM·KSD 와 개인 스키마(ICAM_T1 등)를 만들고 권한까지 실제처럼 둔다.

  python -m unittest db/tools/tests/test_load_personal.py -v
H2 jar 는 ~/.m2 에서 찾는다(없으면 건너뜀). 데이터는 모두 가짜.
"""
from __future__ import annotations

import os
import subprocess
import sys
import tempfile
import unittest
from pathlib import Path

ROOT = Path(__file__).resolve().parents[3]
TOOL = ROOT / "db" / "tools" / "load_personal.py"
H2 = sorted((Path.home() / ".m2" / "repository" / "com" / "h2database" / "h2").glob("*/h2-*.jar"))

SETUP = """
CREATE SCHEMA ICAM; CREATE SCHEMA KSD; CREATE SCHEMA ICOM;
CREATE TABLE ICAM.SZX0CC (CORP_GR VARCHAR(8), CD VARCHAR(10), NM VARCHAR(50), JUMIN VARCHAR(20));
INSERT INTO ICAM.SZX0CC VALUES ('01','A1','가','111'), ('01','A2','나','222'), ('02','B1','다','333'), ('02','B2','라','444'), ('03','C1','마','555');
CREATE TABLE ICAM.SZX0GM (CD VARCHAR(10), GM VARCHAR(20));
INSERT INTO ICAM.SZX0GM VALUES ('A1','x'), ('A2','y'), ('B1','z');
CREATE TABLE KSD.KSD_T (CORP_GR VARCHAR(8), V NUMBER);
INSERT INTO KSD.KSD_T VALUES ('01', 1), ('02', 2);
CREATE TABLE ICAM.NOT_IN_MINE (A VARCHAR(1));
CREATE SCHEMA ICAM_FA;
CREATE TABLE ICAM_FA.WGRPCODE (GRPCODE VARCHAR(10), SUBCODE VARCHAR(20), SUBNAME VARCHAR(90));
INSERT INTO ICAM_FA.WGRPCODE VALUES ('BOSU','.','보수'), ('BOSU','Z1','가짜1'), ('CBU','Z2','가짜2');
CREATE USER ICAM_T1 PASSWORD 'pw';
CREATE SCHEMA ICAM_T1 AUTHORIZATION ICAM_T1; CREATE SCHEMA KSD_T1 AUTHORIZATION ICAM_T1; CREATE SCHEMA ICOM_T1 AUTHORIZATION ICAM_T1;
CREATE SCHEMA ICAM_FA_T1 AUTHORIZATION ICAM_T1;
CREATE TABLE ICAM_FA_T1.WGRPCODE (GRPCODE VARCHAR(10), SUBCODE VARCHAR(20), SUBNAME VARCHAR(90));
CREATE TABLE ICAM_T1.SZX0CC (CORP_GR VARCHAR(8), CD VARCHAR(10), NM VARCHAR(50), JUMIN VARCHAR(20), NEW_COL VARCHAR(5));
CREATE TABLE ICAM_T1.SZX0GM (CD VARCHAR(10), GM VARCHAR(20));
CREATE TABLE KSD_T1.KSD_T (CORP_GR VARCHAR(8), V NUMBER);
GRANT SELECT ON SCHEMA ICAM TO ICAM_T1; GRANT SELECT ON SCHEMA KSD TO ICAM_T1; GRANT SELECT ON SCHEMA ICAM_FA TO ICAM_T1;
CREATE USER ICAM_FA PASSWORD 'pw';
CREATE USER ICAM_T2 PASSWORD 'pw';
"""


@unittest.skipUnless(H2, "H2 jar 없음")
class LoadPersonalTest(unittest.TestCase):

    def setUp(self):
        self.td = tempfile.TemporaryDirectory()
        d = Path(self.td.name)
        self.url = f"jdbc:h2:file:{(d / 'db').as_posix()};MODE=Oracle;DEFAULT_NULL_ORDERING=HIGH"
        (d / "setup.sql").write_text(SETUP, encoding="utf-8")
        subprocess.run(["java", "-cp", str(H2[-1]), "org.h2.tools.RunScript", "-url", self.url, "-user", "sa", "-password", "",
                        "-script", str(d / "setup.sql")], check=True, capture_output=True)
        (d / "members.csv").write_text("id,gitea_user\nT1,t1\nT2,t2\nFA,fa\n", encoding="utf-8")
        self.env = dict(os.environ, ICAM_MEMBERS_FILE=str(d / "members.csv"), ICAM_PERSONAL_JDBC_URL=self.url,
                        ICAM_PERSONAL_USER="ICAM_T1", ICAM_PERSONAL_PWD="pw", PYTHONIOENCODING="utf-8",
                        ICAM_LOAD_LOG=str(d / ".icam" / "load-personal.log"))
        self.dir = d

    def tearDown(self):
        self.td.cleanup()

    def tool(self, *args, user="ICAM_T1", id_="T1"):
        env = dict(self.env, ICAM_PERSONAL_USER=user)
        r = subprocess.run([sys.executable, str(TOOL), *args, "--id", id_, "--jar", str(H2[-1])], capture_output=True, text=True,
                           encoding="utf-8", env=env)
        return r.returncode, r.stdout + r.stderr

    def sql(self, q, user="sa", pwd=""):
        f = self.dir / "q.sql"
        f.write_text(q, encoding="utf-8")
        return subprocess.run(["java", "-cp", str(H2[-1]), "org.h2.tools.RunScript", "-url", self.url, "-user", user,
                               "-password", pwd, "-script", str(f), "-showResults"], capture_output=True, text=True,
                              encoding="utf-8", errors="replace")

    def count(self, table):
        out = self.sql(f"SELECT 'N=' || COUNT(*) FROM {table};").stdout
        return int(out.split("N=")[-1].split()[0].strip("'"))

    def test_plan_writes_nothing(self):
        rc, out = self.tool("plan", "--table", "ICAM.SZX0CC", "--filter", "CORP_GR=01")
        self.assertEqual(rc, 0, out)
        self.assertIn("PLAN", out)
        self.assertIn("CORP_GR = '01'", out)
        self.assertIn("마스킹 규칙 0건", out)
        self.assertEqual(self.count("ICAM_T1.SZX0CC"), 0)

    def test_apply_filter_and_column_mismatch(self):
        rc, out = self.tool("apply", "--table", "ICAM.SZX0CC", "--table", "KSD.KSD_T", "--table", "ICAM.SZX0GM",
                            "--filter", "CORP_GR=01,02")
        self.assertEqual(rc, 0, out)
        self.assertEqual(self.count("ICAM_T1.SZX0CC"), 4)    # 01·02 만, 내 표에만 있는 NEW_COL 은 비움
        self.assertEqual(self.count("KSD_T1.KSD_T"), 2)
        self.assertEqual(self.count("ICAM_T1.SZX0GM"), 3)    # CORP_GR 열이 없는 표는 조건 없이
        self.assertEqual(self.count("ICAM.SZX0CC"), 5)       # 공용은 그대로
        log = (self.dir / ".icam" / "load-personal.log").read_text(encoding="utf-8")
        self.assertIn("ICAM_T1.SZX0CC", log)
        self.assertNotIn("111", log)                         # 값은 기록하지 않는다

    def test_replace_and_where(self):
        self.tool("apply", "--table", "ICAM.SZX0CC")
        rc, out = self.tool("apply", "--table", "ICAM.SZX0CC", "--where", "SZX0CC=CD LIKE 'A%'", "--replace")
        self.assertEqual(rc, 0, out)
        self.assertEqual(self.count("ICAM_T1.SZX0CC"), 2)

    def test_cap_refuse_and_sample(self):
        rc, out = self.tool("apply", "--table", "ICAM.SZX0CC", "--cap", "3")
        self.assertIn("REFUSE", out)
        self.assertEqual(self.count("ICAM_T1.SZX0CC"), 0)
        rc, out = self.tool("apply", "--table", "ICAM.SZX0CC", "--cap", "3", "--sample")
        self.assertEqual(self.count("ICAM_T1.SZX0CC"), 3)

    def test_missing_target_table_skipped(self):
        rc, out = self.tool("plan", "--table", "ICAM.NOT_IN_MINE")
        self.assertIn("기준선을 먼저", out)

    def test_bad_where_refused(self):
        for w in ["1=1; DELETE FROM ICAM.SZX0CC", "CD IN (SELECT CD FROM X@KFIADB)", "1=1 -- x", "CD = (SELECT 1 FROM DUAL FOR UPDATE)"]:
            rc, out = self.tool("apply", "--table", "ICAM.SZX0CC", "--where", f"SZX0CC={w}")
            self.assertNotEqual(rc, 0, w)
            self.assertIn("ERROR", out, w)
        self.assertEqual(self.count("ICAM_T1.SZX0CC"), 0)

    def test_shared_or_special_account_refused(self):
        env_bad = [("sa", "SA"), ("ICAM_FA", "FA")]
        for user, id_ in env_bad:
            self.env["ICAM_PERSONAL_PWD"] = "" if user == "sa" else "pw"
            rc, out = self.tool("apply", "--table", "ICAM.SZX0CC", user=user, id_=id_)
            self.assertNotEqual(rc, 0, user)
        self.env["ICAM_PERSONAL_PWD"] = "pw"
        rc, out = self.tool("apply", "--table", "ICAM.SZX0CC", user="ICAM_T2", id_="T1")
        self.assertIn("다릅니다", out)

    def test_unregistered_id_refused(self):
        rc, out = self.tool("plan", "--table", "ICAM.SZX0CC", id_="ZZ")
        self.assertNotEqual(rc, 0)
        self.assertIn("대응표", out)

    def test_fake_file(self):
        ok = self.dir / "ok.sql"
        ok.write_text("-- 조건: 해지 펀드\nINSERT INTO ${ICAM}.SZX0CC (CORP_GR, CD, NM) VALUES ('09','Z1','가짜;값');\n"
                      "INSERT INTO ${KSD}.KSD_T VALUES ('09', 9);\n", encoding="utf-8")
        rc, out = self.tool("apply", "--fake", str(ok))
        self.assertEqual(rc, 0, out)
        self.assertEqual(self.count("ICAM_T1.SZX0CC"), 1)
        self.assertEqual(self.count("KSD_T1.KSD_T"), 1)
        for bad in ["INSERT INTO ICAM.SZX0CC (CD) VALUES ('X');", "INSERT INTO SZX0CC (CD) VALUES ('X');",
                    "DROP TABLE ${ICAM}.SZX0CC;", "INSERT INTO ${ICAM}.SZX0CC SELECT * FROM T@KFIADB;"]:
            f = self.dir / "bad.sql"
            f.write_text(bad, encoding="utf-8")
            rc, out = self.tool("apply", "--fake", str(f))
            self.assertNotEqual(rc, 0, bad)
        self.assertEqual(self.count("ICAM.SZX0CC"), 5)

    def test_icam_fa_tables(self):
        """ICAM 이 동의어로 쓰는 ICAM_FA 표: 스키마 없이·ICAM 이름으로 지정해도 ICAM_FA 에서 ICAM_FA_<ID> 로."""
        rc, out = self.tool("tables", "--table", "WGRPCODE", "--table", "ICAM.WGRPCODE")
        self.assertIn("ICAM_FA.WGRPCODE", out)
        self.assertNotIn("ICAM.WGRPCODE\t", out)
        rc, out = self.tool("apply", "--table", "ICAM.WGRPCODE", "--filter", "GRPCODE=BOSU")
        self.assertEqual(rc, 0, out)
        self.assertIn("ICAM_FA_T1.WGRPCODE", out)
        self.assertEqual(self.count("ICAM_FA_T1.WGRPCODE"), 2)
        f = self.dir / "fa.sql"
        f.write_text("INSERT INTO ${ICAM_FA}.WGRPCODE VALUES ('ZZ','Z9','가짜');", encoding="utf-8")
        rc, out = self.tool("apply", "--fake", str(f))
        self.assertEqual(rc, 0, out)
        self.assertEqual(self.count("ICAM_FA_T1.WGRPCODE"), 3)
        self.assertEqual(self.count("ICAM_FA.WGRPCODE"), 3)   # 공용은 그대로

    def test_fa_prefixed_account_refused(self):
        self.sql("CREATE USER ICAM_FA_T1X PASSWORD 'pw';")
        with open(self.env["ICAM_MEMBERS_FILE"], "a", encoding="utf-8") as f:
            f.write("FA_T1X,x\n")   # 대응표에 있어도 실행기가 거절해야 한다
        rc, out = self.tool("plan", "--table", "ICAM.SZX0CC", user="ICAM_FA_T1X", id_="FA_T1X")
        self.assertNotEqual(rc, 0)
        self.assertIn("특수 계정", out)

    def test_db_privilege_is_last_line(self):
        """도구를 거치지 않아도 개인 계정은 공용 스키마에 쓸 수 없다(DB 권한)."""
        r = self.sql("INSERT INTO ICAM.SZX0CC (CD) VALUES ('HACK');", user="ICAM_T1", pwd="pw")
        self.assertNotEqual(r.returncode, 0)
        self.assertEqual(self.count("ICAM.SZX0CC"), 5)


if __name__ == "__main__":
    unittest.main()
