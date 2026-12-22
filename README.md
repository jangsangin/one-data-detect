# 알림 아일랜드 (NotiIsland)

선택한 앱의 알림을 카메라 펀치홀 주변의 알약 모양 아일랜드로 보여 주는 LSPosed 모듈입니다.

## 동작
- 알림이 오면 카메라 양옆으로 아일랜드가 나타남 (왼쪽: 앱 아이콘, 오른쪽: 제목·내용)
- 누르기: 카드로 펼침 (긴 내용 최대 6줄)
- 카드 누르기 / 아일랜드 길게 누르기: 알림 열기
- 카드 바깥 누르기: 닫기
- 설정한 시간이 지나거나 알림이 지워지면 자동으로 사라짐

## 빌드 (GitHub Actions)
1. GitHub에 새 저장소를 만들고 이 폴더 내용을 그대로 올립니다 (`.github` 폴더 포함).
2. Actions 탭 → Build APK 실행이 끝나면 Artifacts의 `NotiIsland`를 받습니다.

Termux에서 올릴 때:
```
cd NotiIsland
git init && git add . && git commit -m "init"
git branch -M main
git remote add origin https://github.com/<아이디>/NotiIsland.git
git push -u origin main
```

## 설치
1. APK 설치 → LSPosed에서 모듈 활성화, 적용 범위 **시스템 UI** 체크
2. 시스템 UI 재시작 (또는 재부팅)
3. 앱에서 띄울 앱 체크 → 「테스트 알림 보내기」로 확인

## 유심 1개로 보이기
듀얼심일 때 실행되지 않는 앱에 유심이 1개인 것처럼 보이게 합니다. 다른 앱과 실제 듀얼심에는 영향이 없습니다.
1. 앱의 「유심 1개로 보이기」에서 적용할 앱과 보여줄 유심 선택 (기본값: 데이터 유심)
2. LSPosed → 알림 아일랜드 적용 범위에도 해당 앱을 한 번 체크 (**시스템 UI** 체크는 그대로 둠)
3. 해당 앱을 강제 종료하고 다시 실행

안 되면 LSPosed 로그에서 `유심 1개 표시:` 줄을 확인하세요. 앱이 유심을 어떻게 조회했는지 나옵니다.
네이티브 코드로 직접 검사하거나 서버에서 판단하는 앱에는 통하지 않습니다.

## 문제 해결
- 아무것도 안 뜨면 LSPosed 로그에서 `NotiIsland:` 줄을 확인하세요.
  - `프레임워크 알림 핸들러 후킹 완료` → 알림 감지는 정상
  - `설정 파일 읽기 가능: false` → 모듈 활성화 후 앱을 한 번 열어 설정을 바꿔 보세요
- 위치가 어긋나면 앱의 「가로/세로 위치 보정」으로 맞추세요.

## 사용한 오픈소스
- [SuperLyricApi](https://github.com/HChenX/SuperLyricApi) — 가사 수신, GNU LGPL 2.1
