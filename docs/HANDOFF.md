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
- **2.0 研究版**:持續開發,版本號 `2.0.N`(N = CI 編號)。目前最新 **2.0.115**(之後的版本見 VERSIONS.md 最後一筆)
- **只有 `main` 和 `claude/vr-app-generation-vxzej7` 會發佈到 Releases**(build.yml 的 `if:`);其他分支只編譯測試。曾經有別的專案分支(LINE 訂餐機器人)從舊版分出去、push 後發佈成 2.0.127,把手機蓋回舊版
- 流程:在分支 `claude/vr-app-generation-vxzej7` 開發 → push → 開 PR 合併到 `main`
  → GitHub Actions 編譯、跑啟動測試和 `tools/check_pages.py` → 發佈到 Releases 的 `latest`(VrWebPlayer.apk + version.json)
  → 手機上的 App 自動檢查到新版,詢問是否更新
- **Google 金鑰絕對不能放進 GitHub**:只存在手機的設定(prefs `mapsKey`)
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
- 紅點中心 = 正前方;網頁模式中**不叫出面板**(使用者說用不到;躺著用時抬頭會和往上捲衝突)
- 離開網頁模式:點開影片全螢幕回到看影片,或按手機返回鍵離開 VR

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

**和小慧聊天**(`assets/chat.html`,`SCREEN_MODEL`,首頁第 4 格;取代原本的「3D 立體」)
- 小慧:30 多歲、叫使用者「哥」,常聊以前的回憶、家裡的生活點滴、一起出去玩的趣事(角色設定在 `systemPrompt()`)
- 人物:TalkingHead 1.8.2(MIT,`assets/talkinghead/`)avatarOnly 模式 + `models/brunette.glb`(Ready Player Me,CC BY-NC 4.0 非商業);three.js r186 模組版在 `assets/lib3/`(不用 importmap:talkinghead 和 addons 裡的 `'three'` 已改成相對路徑,更新版本時要再改一次)。網頁錯誤經 `vrApp.log` 記進閃退紀錄(「內建網頁錯誤」)。App 回應 `.mjs/.js` 時強制 `text/javascript`(WebPresentation `shouldInterceptRequest`)
- 坐姿:把 TalkingHead 的所有姿勢換成自訂的椅子坐姿(大腿 / 小腿 -1.57、前臂 ±1.35),人物整體往前移 0.45 公尺,椅子對齊臀部實際位置
- 大腦:Gemini API(免費方案,金鑰 prefs `geminiKey`,網頁經 `window.vrApp.geminiKey()` 取得,只給 App 內建網址);模型清單:穩定版優先、預覽版在後(免費方案預覽版常 503),`callModels` 依序試,5xx 同一個重試一次、429 / 404 換下一個,成功的記在 `xh_textModel` / `xh_ttsModel`;回 JSON(reply / mood / gesture / remember);記憶存在網頁 localStorage(`xh_facts` 最多 40 條、`xh_history` 最近 20 句)
- 速度:實測 gemini-3.5 系列回覆 40~60 秒、語音約 3 秒。對話請求依序試 `thinkVariants`(3 以後:minimal → low → budget 0 → 不帶;2.5:budget 0 → 不帶),400 就換下一種,接受的記在 `xh_think`;對話模型 lite 優先;每次最多 15 秒;畫面下方顯示每次嘗試(`trace`);語音最多 12 秒、只試前 2 個 tts 模型
- 聲音:Gemini 語音合成(只送要說的話,不要加風格指示,會被唸出來;結尾底噪切掉 + 30ms 淡入淡出;tts 模型,女聲可選 Leda / Aoede / Kore…)→ TalkingHead `speakAudio`;中文沒有嘴型模組,依字輪流套嘴型。失敗時改用手機內建語音(`vrApp.say`)
- 聽你說話:Android SpeechRecognizer(zh-TW、即時字幕、要求停頓 2.5 秒才結束;開始前靜音 0.8 秒蓋掉「嗶」聲 `muteBeep`),辨識出一段後網頁再等 `MORE_MS` 2.5 秒接著聽(`vrApp.cancelListen()` 結束),`vrApp.listen()` → `vrHeard(文字, 是否說完)` / `vrListenEnd(原因)`;需要麥克風權限(進入時詢問)
- 流程:進 VR 約 5.5 秒後小慧先打招呼 → 說完自動聽你說(沒聽到兩次就停,拍兩下再說)→ 拍兩下:她在說話時打斷,否則開始聽
- 心得(3D 立體試作):只有人物自己動、沒有互動,體驗平凡;健身教練:戴盒子做運動太重 → 都取消

**電影院陪看(小慧)**(`CinemaMate.kt`,電影院模式 + 網頁瀏覽 / 我的影片 + VR)
- 角色:小慧是女朋友(30 多歲、叫「哥」),和「和小慧聊天」的女兒設定不同,記憶分開存(prefs `gf_history` / `gf_facts`)
- 畫面:`VrRenderer.updateCompanion` 畫 600×1000 圖(上 200 字幕在她頭上方、下 800 人物),`FS_CURVE` 依經緯度貼在左邊隔壁(`compRect` 經度 -80 度),`compNear` 讓兩眼有視差(約 0.75 公尺);圖片在 `assets/companion/0~2.png`(暫用 3D 人物畫的),自選的存在 `filesDir/companion/*.png`(匯入時縮到 600×800、從四周去掉單色背景)
- 操作:看向左邊(`lastAz < -0.45`)拍兩下 = `talk()`;她說話時拍兩下 = 停;語音辨識結果依畫面分給聊天頁或陪看(`heardText` / `listenEnd`)
- Gemini 呼叫邏輯和 chat.html 相同(lite 優先、少思考寫法依序試),但用 Kotlin 寫(電影院是 App 自己畫的,不是網頁);語音 AudioTrack 播放;影片音量用 JS 設 `video.volume`(0.2 / 1.0)
- 只告訴她影片標題和播放時間,不送畫面(使用者擔心免費額度)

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
- 上架 Google Play 前必須處理的事:見 [VERSIONS.md](VERSIONS.md) 最後一段

## 8. 開發時的檢查方式
- 本機沒有完整 Android 編譯環境:用 `kotlinc` + android-all.jar + 少量 androidx.webkit 替身檔檢查 Kotlin 能不能編譯
- 內建網頁:`python3 tools/check_pages.py`(CI 也會跑)
- 著色器(GLSL):可以用無頭 Chromium 的 WebGL(SwiftShader)編譯、畫測試圖檢查
- 真正的效果一定要請使用者在手機上試;改動前後都用繁體中文說明要怎麼測
