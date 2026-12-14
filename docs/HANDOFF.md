# 開發交接(VR網頁播放器)

換新的對話時,先讀這份文件,再看 [README.md](../README.md)(操作說明)和 [VERSIONS.md](VERSIONS.md)(版本紀錄)。

## 1. 使用者與合作方式
- 使用者用**繁體中文**溝通,回覆也用繁體中文
- 習慣:**先討論,確認後才實作**。使用者說「照這樣做 / 好,改」才動手
- 測試手機:小米 9(MIUI、Android 11),用 Cardboard 類的 VR 盒子
- 目標族群:長輩、行動不便者(坐著用)。很在意**頭暈**,操作要簡單、移動要緩慢
- 不想付費:Google 地圖只在免費額度內使用

## 2. 版本與發佈流程
- **1.0 自用完整版**:標籤 `v1.0`,已定版,不再修改
- **2.0 研究版**:持續開發,版本號 `2.0.N`(N = CI 編號)。2026-12-09 交接時最新 **2.0.152**(之後的版本見 VERSIONS.md 最後一筆)
- **只有 `main` 和 `claude/vr-app-generation-vxzej7` 會發佈到 Releases**(build.yml 的 `if:`);其他分支只編譯測試。曾經有別的專案分支(LINE 訂餐機器人)從舊版分出去、push 後發佈成 2.0.127,把手機蓋回舊版
- 流程:在分支 `claude/vr-app-generation-vxzej7` 開發 → push(這個分支本身就會發佈,不必開 PR;使用者沒要求不要開 PR)
  → GitHub Actions 編譯、跑啟動測試和 `tools/check_pages.py` → 發佈到 Releases 的 `latest`(VrWebPlayer.apk + version.json)
  → 手機上的 App 自動檢查到新版,詢問是否更新
- **Google 金鑰絕對不能放進 GitHub**:只存在手機的設定(prefs `mapsKey`)
- **Gemini 金鑰**(電影院陪看用)也一樣:使用者在 App 設定輸入,只存在手機(prefs),不要在對話裡要金鑰
- 確認 CI:`gh api repos/cckcck67/124/commits/<sha>/check-runs`;發佈版本名:`gh api repos/cckcck67/124/releases/tags/latest --jq .name`
- `chat/` 資料夾是另一個 App(整人聊天),不是這個專案,不要動

## 3. 架構與檔案
網頁 WebView → 私有虛擬螢幕(VirtualDisplay + Presentation,正方形 L×L)→ OpenGL 材質 → 2D 畫一份 / VR 左右各一份

| 檔案 | 內容 |
|---|---|
| `app/src/main/java/com/cck/vrweb/MainActivity.kt` | 主畫面:首頁、設定、網址列、VR 模式、頭部追蹤、面板邏輯、拍盒子偵測、播完選單、VR 網頁紅點、YouTube 交給 YouTube App |
| `WebPresentation.kt` | 虛擬螢幕上的 WebView:載入網頁、影片控制(JS)、模擬點擊、全螢幕、網頁記憶體不足重建、Google 地圖錯誤代碼 |
| `VrRenderer.kt` | OpenGL 繪圖:2D、左右3D、VR180、上下VR、環顧、電影院(圓柱 / 球形、邊緣拉伸)、面板與紅點疊加 |
| `Hud.kt` | 科幻風格介面的共用畫法:顏色、斜切角發光框、雷達圈、線條圖示(首頁卡片、設定、我的影片、網址列、VR 面板都用) |
| `VrMenu.kt` | VR 面板的按鈕、設定頁、模式選單、播完選單(重播 / 回到網頁 / 離開 VR)的繪圖與點選判斷 |
| `LocalVideoServer.kt` | 「我的影片」用的本機小伺服器(127.0.0.1,支援拖進度條) |
| `Updater.kt` | 自動更新(下載 APK,用系統安裝畫面安裝) |
| `app/src/main/assets/flight.html` | 空中遊覽:Google 3D 地圖飛行、地圖選點、降落街景、散步、VR 轉向邏輯 |
| `assets/player.html`、`start.html` | 我的影片播放頁、網頁瀏覽起始頁 |
| `HandTracker.kt`、`HandGesture.kt` | VR 中用手操作:原生鏡頭(Camera2)+ MediaPipe 手部辨識(App 內建模型)、捏 / 握拳判斷(`HandGestureTest` 自動測試) |
| `HandTest.kt`、`assets/handtest.html` | 手勢測試頁(設定頁進入):相機權限、電池溫度、震動、轉橫式;MediaPipe 手部辨識在網頁裡跑 |
| `tools/check_pages.py` | CI 檢查內建網頁的 JS 語法 |

## 4. 目前主要行為與參數(調整時改這些地方)
**VR 轉向**(flight.html 開頭的常數,空中飛行與街景共用)
- `TURN_DEAD = 40`:頭轉 40 度內畫面不動
- `TURN_HOLD = 2000`:超過門檻要停留 2 秒才開始轉
- `TURN_MAX = 6`:每秒最多轉 6 度;頭往回轉 4 度以上就停,並以當下方向為中心
- `TURN_RANGE = 60`:以正前方為準左右最多 60 度
- `AUTO_TURN_SEC = 5`:拍兩下轉身 90 度的時間

**街景散步**(flight.html)
- 自動散步預設 `walkSec = 6` 秒一步(2~10 秒可調)
- 每步:查位置與日期 → 對準方向(0.5 秒)→ 依距離放大(1.12~2.2 倍、0.7~2 秒)後換成預載的下一張;超過 35 公尺或不同日期改淡入
- 兩層街景(`#sv` / `#sv2`):後面那層預先載入下一張

**空中遊覽**(flight.html)
- 飛低下限 `MIN_ABOVE = 40` 公尺(地標頂端上方);面板飛高 / 飛低每次 1.3 倍(MainActivity `bumpFlight`)
- 到新位置先等 3D 地圖成形(`gmp-steadychange`,最多 10 秒)

**拍盒子兩下**(MainActivity `detectKnock`)
- 加速度尖峰兩次、間隔 0.12~0.6 秒;靈敏度 `KNOCK_LEVELS = 2.5 / 4 / 6`(高 / 中 / 低)
- 點選用「第一下之前」的紅點位置(拍的時候手機會晃)

**VR 網頁紅點**(MainActivity)
- `WEB_EDGE = 0.05`:紅點貼到最邊緣、停 0.35 秒才捲動 / 平移;左右邊緣拍兩下 = 縮小 / 放大
- **VR 網頁工具列**(`openWebBar`、`VrMenu.webBar / favPage`):網頁 scrollY ≤ 2 且紅點在上緣 `WEB_BAR_HOLD_MS`(1.5 秒)叫出;和播完選單一樣紅點跟著頭、只用拍兩下(`menu.knockPage`);收起後紅點要先離開上緣(y > 0.2)才能再叫出。我的最愛 = 書籤(prefs `bookmarks`)
- 紅點中心 = 正前方;網頁模式中**不叫出面板**(使用者說用不到;躺著用時抬頭會和往上捲衝突)
- 離開網頁模式:點開影片全螢幕回到看影片,或按手機返回鍵離開 VR
- 回到網頁(播完選單 / 面板「網頁」)後 `restoreWebLayout`:影片還蓋滿整頁(網站沒還原自己的全螢幕版面)→ 再離開全螢幕 + 真的 Esc 鍵 → 還不行就重新載入、停在原秒數(`loadUrl(url, t, play = false)`)

**直式進 VR**(MainActivity `setVr`)
- 直式時一律先暫停影片 → 轉橫式 → 等 0.8 秒網頁排好才進 VR;2.5 秒還沒轉好就直接進
- 記憶體不足造成的「跳出去」也有發生過:查原因先看設定頁「閃退紀錄」(`filesDir/crash.txt`)

**VR 檢測**(MainActivity「VR 檢測」區塊、`CalibArt.kt` 畫檢測圖、`VrRenderer.calib`)
- 開始前輸入 VR 盒子的鏡片中心距離(公釐,`lensMm`),`ipdForLens` 依螢幕實際尺寸換算左右間距(兩眼畫面中心距離 = 鏡片距離)
  - 使用者的盒子:鏡片約 68mm、沒有 QR Code、磁鐵環感應不到(不做磁鐵點選)
  - 舊的「兩眼一起看」間距檢測會被眼睛自動對焦騙(曾量出 -0.164 ≈ 50mm),已改成只用左眼看格子左右對稱
- 步驟:放正手機(中間白線)→ 左右間距(只給左眼)→ 鏡片校正 `k` → 中間空隙 `gapFlat/gapSphere` → 畫面大小 `zoom`(「VR視野」一排紅圓的測試使用者看不出差別,已拿掉,程式還留著 `STEP_FOV`)
- 存檔時清掉 `m模式_ipd/gap/zoom/fov` 與 `fly_*`;頭轉超過 5 度開始調、25 度最快;拍兩下或點螢幕 = 下一步;返回鍵 = 取消

**依影片自動調整**(MainActivity `autoAdjust`,設定 `autoAdjust` 預設開)
- 2D 全螢幕影片:`VrRenderer.fitZoomFactor` 依影片內容比例算 `autoZoom`(乘在畫面大小上)
- 左右3D(平面):每秒 `analyzeDepth` 把畫面縮成 320×90 讀回,`StereoDepth.farDisparity` 區塊比對取第 85 百分位當最遠景物,換算成 `autoIpd`(最多 ±0.05,每秒最多變 0.005)

**VR180 自動對齊**(`VrRenderer.analyzeDepth` 的 VR180 分支、FS_180 的 `uYaw`)
- 每 2 秒取兩眼半球正中間(左右 90 度、上下 50 度)縮成 160×90 比對,`StereoDepth.farDisparity` 的遠方視差 × 0.5 = 佔單眼寬度,最多 ±0.03;存在 `autoIpd`,畫的時候兩眼各轉一半(`side * autoIpd / 2`)
- 手動的「左右間距」(`ipd`)仍是移動整個畫面(對準鏡片),和這個分開

**DeoVR**(`DeoVr.kt`,MainActivity `maybeOpenDeoVr`)
- 網站自己的 WebGL 播放器(assets/sharedCanvas-*.js,用陀螺儀)和 App 衝突 → VR 中在影片網頁(短網址 / `/watch/…`)時,背景讀網頁 HTML(帶 cookie),解析 `media:$R[n]={id:…}` 後第一個 `projectionParams`(format 0 單眼 / 1 上下 / 2 左右;projection 0 攤平 / 1 魚眼 / 2 平面;viewAngle)和 `{height,resolution,width,…,url}` 影片檔(只取網址含 `/<id>_` 的)
- `DeoVr.pick`:高度 ≤ prefs `deovrMaxH`(預設 1080)且 `MediaCodecList` 解得動的最大的,HEVC 優先;播放頁 = `assets/player.html?deovr=1&v=…`
- `deovrLeftUrl`:從播放器回到網頁後不要又自動打開;`detectByAspect` 在 DeoVR 播放器時直接用網站的格式(魚眼和 VR180 比例一樣)
- 雲端開發環境要允許 deovr.com 才看得到網頁(2026-12 已加)

**魚眼模式**(`MODE_FISHEYE = 6`,FS_180 的 `uFish` 分支,等距魚眼):`VrRenderer.viewAngle` = 網站的視角,0 = 不知道(VR180 用 180、魚眼用 190);`isHalfSphere` = VR180 或魚眼(左右切開、自動對齊)

**擋廣告**(`AdBlock.kt`,prefs `adBlock` 預設開,YouTube 不處理)
- `shouldInterceptRequest` 擋廣告網域(清單在 `AdBlock.HOSTS`,網友回報擋不到時加網域);`shouldOverrideUrlLoading` 擋跳到廣告網站
- 每個網頁和框架一開始注入 `AdBlock.SCRIPT`:`window.open` 失效、藏浮動小框(影片播放中不掃)、每 1.5 秒找「跳過廣告」按鈕點下;主畫面另由 App 用真的點擊按(`tapSkipButton`)

**定時查網頁**(MainActivity `tick`):影片位置連續 3 次沒變 → 每 `RECT_SLOW_MS`(2 秒)才查;換模式 / 換網頁 / 全螢幕切換時 `refreshCropSoon()` 恢復每 0.4 秒

**電影院陪看(小慧)**(`CinemaMate.kt`;電影院模式 `MODE_CURVE` + 網頁瀏覽 / 我的影片 + VR 時顯示,MainActivity `updateCompanion`)
- 角色:小慧是女朋友(30 多歲、叫「哥」),話題是回憶、家常、出遊;每次回 1~2 句、40 字內。記憶存在 prefs `gf_history`(最近 20 句)、`gf_facts`(最多 40 條),設定裡可清除
- 畫面:`VrRenderer.updateCompanion` 畫 600×1000 圖(上 200 字幕在她頭上方、下 800 人物,貼齊下緣),`FS_CURVE` 依經緯度貼在空間中(`compRect` = 中心經度、中心緯度、半寬、半高,弧度),`compNear` 讓兩眼有視差(0.043 ≈ 0.75 公尺)
- **位置可自己調**:設定「小慧的大小和位置」→ prefs `compSize`(50~200%,也乘在 `compNear`,越大越近)、`compUp`(±20 度)、`compAngle`(左邊 40~100 度,預設 80);`CinemaMate.applyPlacement` 換算成 `compRect`(放大時以下緣為準)。原因:不同照片的距離感不同,使用者不想一直請你改數字
- 圖片:內建 `assets/companion/0~2.png`(用 3D 人物畫的半身暫用圖;全身照看起來很遠);自選的存在 `filesDir/companion/*.png`(匯入時縮到 600×800、從四周 flood fill 去掉單色背景,最多 6 張,每 25 秒換姿勢);載入時 `cropToPerson` 切掉透明空白,讓不同照片大小一致。使用者用過網路上的真人照片,已提醒肖像權,建議 AI 生成
- 操作:看向左邊(`lastAz < -0.45`)或她正在聽 / 說時拍兩下 = `talk()`;說話時拍兩下 = 停。語音辨識 zh-TW;辨識開始的「嗶」聲用靜音 0.8 秒蓋掉(`muteBeep`);最後一句後再等 2.5 秒(`MORE_MS`)才送出,讓長輩停頓不會被切斷
- Gemini(REST,免費方案):列出模型,文字用穩定版 flash、**lite 優先**;「少思考」寫法依序試(minimal → low → budget 0 → 不帶),成功的記在 `gfThink_模型`;每次 15 秒逾時,503 / 429 / 404 換下一個。回覆約 3 秒
- 語音:Gemini TTS 模型(flash 優先、**記住上次成功的** `gfTtsModel`,最多試 3 個、各 15 秒),24kHz PCM 用 AudioTrack 播;切掉結尾底噪(避免沙沙聲)、頭尾淡入淡出;**只送要唸的文字**(加風格指示會被唸出來)。失敗才用手機 TTS,字幕會加「(這句是手機語音)」。聲音 6 選 1(`gfVoice`,設定「小慧的聲音」可試聽)
- 說話時影片音量用 JS 設 `video.volume` 0.2,說完回 1.0
- 只告訴她影片標題和播放時間,**不送畫面**(使用者擔心免費額度)
- 使用者 2026-12 說「先暫定這樣,告一段落」:等他實際用一陣子再回報(位置、聲音、雜音)

**手勢測試**(`HandTest.kt` + `assets/handtest.html`,設定「手勢測試」)
- 一般 WebView 疊在畫面上(不經過虛擬螢幕 / VR 繪圖);App 先要相機權限(`REQ_CAMERA`),網頁的 getUserMedia 由 `onPermissionRequest` 只給相機;離開 App(onPause)就關掉
- MediaPipe Tasks Vision 0.10.14(cdn.jsdelivr.net)+ `hand_landmarker.task` float16(storage.googleapis.com),**第一次要網路**,沒有打包進 APK(約 +27MB);GPU 失敗改 CPU;`numHands: 1`、VIDEO 模式
- 手勢用 MediaPipe 的 `worldLandmarks`(真實 3D,公尺)判斷,手指朝向鏡頭也不會變短;紅點用畫面座標
- 捏 = 拇指尖到食指尖 ÷ 手掌長度 < 0.30(> 0.45 才算放開),而且:食指伸出(指尖到手腕 > 食指根部到手腕 × 1.15)、拇指最靠近的是食指指尖(不是食指 / 中指第二關節)、不是握拳、維持 0.1 秒。使用者回報 2.0.154「握拳會被當成捏」才加這些條件
- 握拳 = 四指尖都比第二關節靠近手腕,停 0.3 秒記一次;張開手掌 = 四指尖都比第二關節離手腕遠 1.15 倍、停 0.8 秒
- 紅點 = 拇指尖和食指尖的中間(捏的時候不會跑掉,平滑 0.5),點選用捏之前 0.1 秒的位置
- 「放進盒子測試」:轉橫式,左右兩眼同一張畫面;`REACH = 0.6`:手在鏡頭中間 60%(黃框)移動,紅點就走遍整個單眼畫面(使用者回報手一到鏡頭邊角、手不完整就辨識不到);鏡頭畫面縮小放在下方;5 個圓圈(中間一排 4 個 + 上面 1 個);返回鍵 = 回結果頁,再返回 = 回設定
- 「鏡頭資訊」(`Bridge.cameras`):Camera2 列出的鏡頭、實體鏡頭、焦距換算視角、`CONTROL_ZOOM_RATIO_RANGE`(下限 < 1 = 可用廣角)、0~9 號沒列出但讀得到的。小米 9 有 117 度廣角,但 MIUI 通常只給指定 App 用,網頁的「換鏡頭」看不到;等使用者回傳資訊再決定要不要改原生鏡頭
- 結果:鏡頭名稱、每秒偵測、每次毫秒、最近 10 秒看到手的比例、手的大小(越小越遠)、捏 / 張開手掌 / 點中次數、電池溫度起訖、過熱狀態;「複製結果」
- 電腦上測試:Playwright + `--use-fake-device-for-media-stream`,把 CDN 網址 route 到 `npm pack @mediapipe/tasks-vision@0.10.14` 的檔案(雲端環境擋 jsdelivr,npm 和 storage.googleapis.com 可以);`window.__feedHand(21點)` 可直接送假的手測手勢判斷

**VR180 用手操作**(MainActivity「VR 中用手操作」區塊、`HandTracker`、`HandGesture`)
- 2.0.159 第一版用發光手 + 隨時偵測;使用者實測後改成(2.0.160 起):
  - 2.0.160 試過「真實的手」(鏡頭畫面用手形遮罩剪下來,程式在 commit fe60f31):使用者說顏色不對、不如發光手 → 2.0.161 改回**半透明發光手**;大小試過 0.48(太小)→ 2.0.163 回到 `HAND_SCALE = 0.6`
  - 紅點位置試過:兩指中間(亂跑)→ 拇指尖(握手時會移動)→ 手掌中心(擋在手裡)→ 2.0.163 **像握手把的前端**:`HandGesture.pointer` = 手掌中心(手腕、食指 / 中指 / 小指根部平均)+ `AHEAD`(1.5)×(手腕 → 中指根部),只顯示紅點、不畫手把;手勢測試頁也一樣。發光手畫在紅點後面
  - **扣掉頭的轉動**(2.0.161,使用者回報轉頭時手會跑):`recordHead` 記最近 1 秒頭的方向,`headAt(拍照時間)`(`Frame.capturedAt` = 拿到畫面時間 − 40 毫秒);手的方向 = 頭的方向 + 手在鏡頭裡的角度(用鏡頭焦距 / 感光元件算出的視角 `Frame.fovX/fovY`);紅點 = 手的方向離參考方向多遠。參考方向:面板打開時(`setMenu` 清掉 `handRefSet`)或面板沒開時手重新出現時 = 當時頭的方向,手在鏡頭中間 = 面板中間
  - 範圍:0.6 → 0.8 → 2.0.163 `HAND_REACH = 0.9`(使用者要最大的 0.9):手移動 0.9 × 鏡頭視角(小米 9 約左右 61 度、上下 48 度)走完面板寬 / 高;手勢測試頁的黃框也是 90%(測試頁沒有扣頭的轉動)
  - **兩隻手**(2.0.164):`setNumHands(2)`,兩隻都畫發光手;紅點 / 捏跟**先出現的那隻**(使用者選的),`HandPicker` 用「離上次手掌中心最近」認手(MediaPipe 順序不固定),它離開才換另一隻(換手時 `gesture.lost()` 重新開始);`HandPickerTest`。兩隻手同時在時辨識量多約一半
  - 使用者也提過「只看到部分的手(影子)也要顯示」:建議降低辨識門檻 + 手消失後發光手停留 0.5 秒,**使用者說先試上面三項,這項還沒做**
  - **面板按鈕「手開 / 手關」**(`VrMenu.BTN_HAND`,只在 VR180,放在「置中」前面,`refreshHandButton`):按「手開」才開鏡頭持續偵測(面板收起也繼續),按「手關」關;離開 VR / 換模式 / VR 檢測自動關(`menu.handOn` 不存檔)。設定頁的開關已拿掉;沒有相機權限時 VR 中提示去「手勢測試」允許
- 面板打開且 0.3 秒內看過手(`handActive`)→ 紅點跟著手(menuStep 不再用頭移動紅點)。捏 = 按捏之前 0.1 秒紅點位置的按鈕(`cursorBefore` → `handClick`);面板沒開時捏不做事
- 原生 MediaPipe `com.google.mediapipe:tasks-vision:0.10.14`(Google Maven;雲端開發環境連不到 dl.google.com,本機只能用替身類別檢查,真正編譯靠 CI)。模型 `assets/hand_landmarker.task` 由 build.yml 下載(.gitignore),手勢測試頁也用。CPU、最多每秒約 20 次;鏡頭 640×480 YUV 縮一半轉 ARGB;`abiFilters` = arm64-v8a、armeabi-v7a;APK 約 33MB
- **距離**(2.0.162,使用者回報「手變成雙影」):疊加層兩眼同位置 = 無限遠,擋在 VR180 影片前面會雙影 → 手開時 `renderer.handNear = HAND_NEAR`(0.0525 弧度 ≈ 0.6 公尺),發光手、面板、紅點一起往中間移(`VrRenderer` 疊加層 `depthPx`,用 fovDeg 換算像素;取代面板距離設定);手關回到原本的面板距離
- 尚未實機驗證:扣掉頭的轉動準不準(方向正負、40 毫秒延遲)、範圍 0.8 好不好用

**網址列**:收起時右上角有「≡」(`barButton`);叫出後網頁再往下捲 40px 以上才收起

**介面風格**(`Hud.kt`):深藍底、發光藍框、斜切角、線條圖示;全部靜止不動(避免頭暈)。對話框用 `res/values/themes.xml` 的 `HudDialog`;flight.html、start.html 用同樣的 CSS 顏色。
**我的影片**:只記錄影片位置(content URI),打開清單時檢查,打不開(被移動 / 刪除)就自動移除
「2D曲面」模式已改名「電影院」(程式內部仍是 `MODE_CURVE`,設定值不變)

## 5. 已經決定不做 / 已移除的事(和原因)
- **3D 照片(立體圖)**:效果不明顯,已刪除
- **8K 畫質**:小米 9 會當機,已移除
- **App 內的 YouTube VR 播放器**:WebView 裡 YouTube 的 VR 影片轉動範圍被限制、畫面跳動,查不出原因 → 改成 VR 影片按全螢幕時交給 **YouTube App** 播放(App 有 Cardboard 眼鏡模式),播完自動回來
- **把街景的負片顏色改回正常**:那是 Google 對沒綁帳單的限制,改顏色等於繞過付費機制,違反使用條款,不做
- **預先下載 3D 地圖 / 街景到手機**:Google 使用條款禁止預先下載與儲存,不做;只使用瀏覽器一般的暫存
- **凝視地面前進(黃色箭頭)**:使用者要求刪除
- **健身教練(長輩坐著做頸部伸展)**:試作過(2.0.133,程式在 git 紀錄 46a2382)。教練坐在前方示範、量頭的轉動才數下一下、中文語音朗讀,都運作順暢;但戴著 VR 盒子做頭部運動太重、不適合,而且只量得到頭,互動感和看影片差不多 → 取消。心得:手機 VR 適合坐著、頭小幅轉動、慢慢看的體驗
- **和小慧聊天(首頁第 4 格,3D 人物 TalkingHead + Gemini)**:2.0.144 移除,程式在 commit f2ec7e7 的前一版(`git show f2ec7e7~1:app/src/main/assets/chat.html`)。對話和語音都順,但 3D 人物只會小幅動、像放動畫,使用者覺得沒用 → 改成電影院陪看。另外試過 Meshy / Mixamo / Sketchfab 的 3D 人物,對使用者太難操作
- **擷取 YouTube App 畫面放進自己的 VR**:延遲大、容易暈,而且 YouTube App 本身就有 VR 模式,不做

## 6. Google 地圖金鑰與費用
- 使用者的專案:Maps Platform Demo Project(已綁定帳單)
- 需要的 API:Maps JavaScript API、Map Tiles API(Elevation API 可選)
- 建議的每天上限(Maps JavaScript API 的配額頁):Map loads per day = 300、3D Map loads per day = 30
  (下次對話可先確認使用者是否已設定)
- 預算提醒:當時清單中沒有地圖服務可選,使用者決定暫不設定
- 上架給大眾時的費用問題還沒決定(選項:使用者自備金鑰、付費解鎖、換免費資料來源),先給長輩試用看反應

## 7. 待辦與想法
- 長輩試戴:空中遊覽、街景散步、YouTube 360 旅遊影片,收集反應
- 語音指令(固定指令:前進、停、迴轉、起飛、降落):要麥克風權限、耗電;建議「拍盒子後開始聽一句」,尚未做
- 電影院的「鏡面補邊」:使用者說再看看,尚未決定
- 首頁「編輯旅程」(自己拍的旅行影片 + 註解):只留位置,尚未做
- 小慧:如果使用者覺得設定頁調位置不方便,可做「戴著盒子拍盒子調大小」;語音結尾雜音偶爾還有(已切尾端底噪)
- 上架 Google Play 前必須處理的事:見 [VERSIONS.md](VERSIONS.md) 最後一段

### 2026-12 這一輪:已做、等使用者實測回報
- 2.0.148~150 回到網頁卡住 → 自動重新整理(`restoreWebLayout`);使用者回報 2.0.149 還會卡,2.0.150 改成也偵測 canvas / 框架,**尚未回報結果**
- 2.0.149 播放停頓(查詢變慢)→ 使用者說「有比較少」;VR180 自動對齊 → 「舒服多了」
- 2.0.149 擋廣告 → 尚未回報(擋不到就把網域加進 `AdBlock.HOSTS`)
- 2.0.151 VR 網頁工具列 → 尚未回報(1.5 秒是否合適、網頁內區塊捲動的網站會不會誤叫出)
- 2.0.152 DeoVR 改用 App 播放器 + 魚眼模式 → 尚未回報;測試網址 deovr.com/0skqn4(左右 190 度攤平,VR180)。魚眼數學是等距魚眼,沒有實機驗證過
- 如果停頓還是有:下一步是 VR 中的「檢測資訊」(App 畫面卡頓、影片掉格、已載入秒數),當時提過、還沒做

### 討論過、還沒決定(使用者說「先詢問」)
- **用手控制(像 Quest 3 手勢)**:建議 MediaPipe Hands(背面鏡頭,離線)。手 = 紅點、捏一下 = 點選、張開手掌 = 面板、上下揮 = 捲動;拍盒子兩下保留。限制:鏡頭在角落視野窄、單鏡頭沒有深度、手舉久會累、會燙。2.0.154 起有「手勢測試」頁(見第 4 節)。使用者回報:速度蠻快;廣角開不了;手到邊角辨識不到;握拳被當成捏 → 下一版已改(見第 4 節),2.0.156 實測(2026-12-14):盒子裡每秒 20 次(盒外 28 次、每次 33 毫秒);捏 6 次全部點中圓圈、沒點錯;握拳 3 次沒被當成捏;1 分多鐘電池 36→37 度、狀態正常。鏡頭資訊:只開放 0(背面主鏡頭,水平 68 度)和 1(前面),沒有實體鏡頭、縮放下限 1.0 → **小米 9 的廣角不開放給 App,不做原生鏡頭**;手要舉在正前方約 68 度的範圍內。使用者決定:先做 **VR180 用手操作**(見第 4 節),等實測回報。之後可擴大到其他模式(魚眼、電影院、VR 網頁紅點)。之後再決定要不要做進 VR 操作(若做,可考慮改用 Android 原生 MediaPipe,離線、較快)
- **藍牙遊戲手把**:使用者說可以買(建議支援 Android、有搖桿的)。買了之後可加進 App 操作 / 遊戲
- **VR 小遊戲**:不能玩現成 WebXR 網頁遊戲(WebView 不支援、會和 App 搶陀螺儀);建議在 App 內做(像空中遊覽一樣放首頁):打氣球(建議先做)、找東西、投籃、翻牌,只用轉頭 + 拍兩下(或手把)
- **去背(單色背景)影片**:使用者的影片是單色背景(綠、灰等)的 AR 用影片。提案:App 即時色鍵去背(看四個角落自動找背景色、邊緣柔化),人物放在黑底或 360 照片場景,位置大小可調(像小慧)。待確認影片是左右 3D 還是平面。使用者更在意「能不能互動」→ 和手勢控制一起考慮
- **GitHub 參考**:手勢 MediaPipe、vladmandic/human;3D / 遊戲 three.js、A-Frame、Babylon.js;2D 轉 3D 影片 nagadomi/nunif

## 8. 開發時的檢查方式
- 本機沒有完整 Android 編譯環境:用 Kotlin 編譯器檢查能不能編譯。做法:`/opt/gradle-*/lib/kotlin-compiler-embeddable-*.jar`(Gradle 內附)+ Maven 的 `org.robolectric:android-all:11-robolectric-6757853`(repo.maven.apache.org,repo1 可能 429)+ 少量 androidx.webkit 替身檔(WebViewAssetLoader、WebViewFeature、WebViewCompat、ScriptHandler、WebSettingsCompat),`K2JVMCompiler -no-stdlib -cp android-all.jar:kotlin-stdlib.jar` 編 `app/src/main/java/com/cck/vrweb/*.kt`;**CI 是 Kotlin 1.9.24**,本機編譯器是 2.0,要加 `-language-version 1.9` 才抓得到舊版不支援的寫法(例如 LongArray 元素 `+=` Int)
- Kotlin `"""…"""` 字串裡的 `$R` 會被當成變數(Android 有 `R` 類別,編得過但內容錯),要寫 `${'$'}R`
- GitHub 編譯常被 Maven Central 限流(429):settings.gradle.kts 先用 Google 的鏡像站 maven-central.storage-download.googleapis.com;還是 429 就重跑一次
- 雲端環境的網路:已允許 deovr.com、www.deovr.com(其他網站被擋時要請使用者同意加入)
- 內建網頁:`python3 tools/check_pages.py`(CI 也會跑)
- 著色器(GLSL):可以用無頭 Chromium 的 WebGL(SwiftShader)編譯、畫測試圖檢查
- 真正的效果一定要請使用者在手機上試;改動前後都用繁體中文說明要怎麼測
