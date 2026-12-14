# 네이버 블로그 복사기 (PC용) — `pc-helper/`

폰 앱(`NaverBlogPoster`)과 같은 일을 **PC에서** 합니다. 워드 문서(`.docx`)를 열어
**제목**과 **본문(표·굵게·기울임·목록)** 을 클립보드로 옮기고, 네이버 블로그 글쓰기 화면에
`Ctrl+V` 로 붙여 넣기만 하면 됩니다. 문서는 컴퓨터 밖으로 나가지 않습니다(인터넷 전송 없음).

- 버전: **v1.0.0**
- 지금 쓰는 방법: **파이썬 소스로 바로 실행** (아래 1번)
- 실행 파일(.exe): 빌드를 돌리면 나옵니다 (아래 4번, GitHub Actions)

## 1. 윈도우에서 바로 쓰기 (파이썬 소스)

1. 이 폴더를 통째로 PC에 풀어 둡니다 (예: `C:\NaverBlogHelper`, 바탕화면도 됨).
2. 파이썬이 없으면 https://www.python.org/downloads/windows/ 에서 **Python 3.12** 를 설치하고,
   설치 화면의 `[v] Add python.exe to PATH` 를 **꼭 체크**합니다.
3. **`run_windows.bat` 을 두 번 누릅니다.**
   - 처음 한 번은 필요한 부품(`python-docx`, 끌어다 놓기용 `tkinterdnd2`)을 자동으로 받아 설치하므로 1~2분 걸립니다.
   - 다음부터는 바로 창이 열립니다. (`NaverBlogHelper.pyw` 를 두 번 눌러도 됩니다)
4. 창에서 `.docx` 를 끌어다 놓거나 `[파일 선택]` → `[1. 제목 복사]` → `[2. 본문 서식 복사]` →
   `[3. 네이버 블로그 글쓰기 열기]` 순서로 쓰면 됩니다.

맥에서도 `python3 app.py` 로 창이 열리지만, **서식 있는 복사(CF_HTML)는 윈도우 전용**이라
맥에서는 본문이 글자만 복사됩니다.

### 쓰는 순서

1. `.docx` 파일을 창 위로 **끌어다 놓거나** `[파일 선택]` 을 누릅니다.
2. 파일 이름 옆에 `문단 9 · 표 1 · 목록 5 · 201자` 요약이 나옵니다.
3. 제목칸에서 제목을 확인·수정하고 **[1. 제목 복사]** → 네이버 글쓰기 **제목칸에서 Ctrl+V**
4. **[2. 본문 서식 복사 (표 · 글자 그대로)]** → 글쓰기 **본문칸에서 Ctrl+V**
   (표 테두리·셀·굵게·기울임·번호/불릿 목록이 그대로 들어갑니다)
5. **[3. 네이버 블로그 글쓰기 열기]** → 기본 브라우저로 `blog.naver.com/ju78young?Redirect=Write`

> 사진은 클립보드로 옮길 수 없습니다. 글쓰기 화면에서 `[사진]` 버튼으로 넣어 주세요.
> 서식이 깨지는 곳에서는 본문칸에 `Ctrl+Shift+V`(서식 없이 붙여넣기)를 써도 됩니다.

## 2. 어떻게 동작하나

| 부분 | 내용 |
|---|---|
| `docx_reader.py` | `.docx`(ZIP+XML)를 `python-docx` 로 읽어 문단·제목·목록·표(칸 병합 포함)를 문서 순서대로 뽑고, 제목은 ①Title 스타일 ②`제목:` 이름표 ③제목1 ④첫 문단(80자 이하) 순서로 고릅니다. `#`, `제목:`, 따옴표는 떼어 냅니다. |
| `html_builder.py` | 본문을 **인라인 스타일만 쓰는 HTML 조각**으로 바꿉니다(외부 CSS·class 없음). 표는 `border-collapse` + 셀 테두리, 머리줄은 회색 음영, 목록은 `<ul>`/`<ol>` 로 묶습니다. |
| `cf_html.py` | Windows 클립보드에 **`CF_HTML`(HTML Format) + `CF_UNICODETEXT`** 를 함께 넣습니다. `ctypes` 로 `user32`/`kernel32` 를 직접 부르므로 추가 C 패키지가 필요 없습니다. 헤더의 `StartHTML`/`EndHTML`/`StartFragment`/`EndFragment` 는 **UTF-8 바이트 오프셋**(10자리 고정폭)으로 계산하고, 쓰기 전에 스스로 검증합니다. |
| `NaverBlogHelper.pyw` | 두 번 눌러 실행하는 시작 파일 (콘솔 창 없이). |
| `run_windows.bat` | 파이썬 확인 → 첫 실행 부품 설치 → 창 띄우기. 파이썬이 없으면 설치 안내. |
| `설치방법.txt` | PC에 두고 보는 한글 안내. |

## 3. 점검

- 단위 테스트: `python -m unittest discover -s pc-helper/tests -v` (파싱·HTML·CF_HTML 46개)
- GUI 스모크(리눅스 개발환경): `sh pc-helper/tests/run_gui_xvfb.sh <출력폴더> 900x760`
- 자체 점검: `python app.py --selftest --docx sample.docx --out selftest.txt`

## 4. 실행 파일(.exe) 빌드 — 보류 중

`.github/workflows/build-pc-helper.yml` 이 있으면 GitHub Actions(`windows-latest`)가 단위 테스트 →
PyInstaller `--onefile --windowed` 빌드 → exe 자체 점검(`--selftest`) → 아티팩트 업로드까지 합니다.
지금은 Pickle 의 GitHub 권한에 워크플로 파일 쓰기가 없어 그 파일을 올리지 못했습니다.
사본이 `pc-helper/build-pc-helper.yml` 에 있으니, GitHub 웹에서
`.github/workflows/build-pc-helper.yml` 로 한 번 만들어 두면 그때부터 자동으로 빌드됩니다.

```powershell
# 윈도우에서 직접 빌드할 때
pip install -r pc-helper/requirements.txt pyinstaller
pyinstaller --noconfirm --clean --onefile --windowed --name NaverBlogHelper `
  --icon pc-helper/assets/app.ico --version-file pc-helper/ver_info.txt `
  --collect-all tkinterdnd2 --collect-data docx pc-helper/app.py
```

> **릴리즈는 만들지 않습니다.** 안드로이드 앱이 `releases/latest` 의 `.apk` 로 업데이트하므로,
> PC용 빌드는 아티팩트(`gh run download`)로만 받습니다.
