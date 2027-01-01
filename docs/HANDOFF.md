# 開發交接(VR網頁播放器)

換新的對話時,先讀這份文件,再看 [README.md](../README.md)(操作說明)和 [VERSIONS.md](VERSIONS.md)(版本紀錄)。
介面改進的待選清單見 [UI_REVIEW.md](UI_REVIEW.md)(2026-12-21 介面健檢)。

## 1. 使用者與合作方式
- 使用者用**繁體中文**溝通,回覆也用繁體中文
- 習慣:**先討論,確認後才實作**。使用者說「照這樣做 / 好,改」才動手
- 測試手機:小米 9(MIUI、Android 11),用 Cardboard 類的 VR 盒子
- 目標族群:長輩、行動不便者(坐著用)。很在意**頭暈**,操作要簡單、移動要緩慢
- 另一支手機:OPPO A72(CPH2067、Android 11、Snapdragon 665、4GB、2400×1080),裝 ReVanced;2027-01-01 起也裝這個 App(從 Google Files 安裝失敗過一次,之後裝成功)
  - 使用者回報(2.0.209):VR 檢測閃退(已修:`pickChoose` 最後一輪改呼叫 `calibAdvance`,測試 `calibrationRunsToTheEnd`);播放較慢、跳幀;橫式網頁寬度不對、不能縮小、點不到右下角全螢幕;影片雙影(檢測沒存成功過,等做完檢測再看)
  - 2027-01-01 使用者同意後做的(2.0.211;使用者在 OPPO A72 實測:跳幀改善許多、VR 右下角全螢幕點得到、做完 VR 檢測後雙影改善許多;手機轉橫的寬度還沒回報):`webZoom` 0.6~3、預設 0.8、記在 prefs `webZoom`(`zoomWeb`、`maxPan` 不可為負;`applySettings` 在紅點模式中不蓋掉);工具列 `BTN_BAR_SMALLER / BIGGER`;720p(prefs 改用 `quality2`,舊 `quality` 由 `loadQuality` 換算);省力模式 prefs `eco` → `updateRenderScale`(VR 中 `holder.setFixedSize` 長寬 × 0.67,2D 不變);轉向後 `WebPresentation.fitWidth`(`zoomBy(0.02)` 縮回最小倍率)。轉橫左右超出的原因是推測(WebView 留著原本倍率),沒有在手機上重現
  - 沒有按「網頁」(紅點)時,VR 裡的網頁仍用「畫面大小」1.4 倍,左右會超出;要操作網頁先按面板「網頁」
- 不想付費:Google 地圖只在免費額度內使用

## 2. 版本與發佈流程
- **1.0 自用完整版**:標籤 `v1.0`,已定版,不再修改
- **2.0 研究版**:持續開發,版本號 `2.0.N`(N = CI 編號)。2026-12-09 交接時最新 **2.0.152**;2026-12-19 交接時最新 **2.0.195**;2026-12-27 交接時最新程式 **2.0.204**;2026-12-31 交接時最新程式 **2.0.207**(之後的版本見 VERSIONS.md)
- **只有 `main` 和 `claude/vr-app-generation-vxzej7` 會發佈到 Releases**(build.yml 的 `if:`);其他分支只編譯測試。曾經有別的專案分支(LINE 訂餐機器人)從舊版分出去、push 後發佈成 2.0.127,把手機蓋回舊版
- 流程:在分支 `claude/vr-app-generation-vxzej7` 開發 → push(這個分支本身就會發佈,不必開 PR;使用者沒要求不要開 PR)
  → GitHub Actions 編譯、跑啟動測試和 `tools/check_pages.py` → 發佈到 Releases 的 `latest`(VrWebPlayer.apk + version.json)
  → 手機上的 App 自動檢查到新版,詢問是否更新
- **Google 金鑰絕對不能放進 GitHub**:只存在手機的設定(prefs `mapsKey`)
- **Gemini 金鑰**(電影院陪看用)也一樣:使用者在 App 設定輸入,只存在手機(prefs),不要在對話裡要金鑰
- 確認 CI:`gh api repos/cckcck67/124/commits/<sha>/check-runs`;發佈版本名:`gh api repos/cckcck67/124/releases/tags/latest --jq .name`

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
| `PseudoDepth.kt` | 偽 3D 的景深圖(清楚 = 近、模糊 = 遠 + 下面較近),平面 2D / 電影院用 |
| `StereoBoost.kt` | VR180 / 魚眼「近景保護」:兩眼區塊比對出真實視差,把太近的部分拉回(原本的「立體加強」已刪除) |
| `RemoteKeys.kt` | 藍牙遙控器分辨按一下 / 按住(純計算,有測試) |
| `VideoFormat.kt` | 我的影片的格式判斷:檔案標記 → 檔名 → 畫面 → 比例 |
| `StereoDepth.kt` | 左右3D / VR180 自動對齊用的最遠景物視差 |
| `CinemaMate.kt` | 電影院陪看小慧(Gemini 對話、看畫面、語音) |
| `DeoVr.kt` | DeoVR 網頁 / JSON / deeplink 解析,App 播放器 |
| `OfflineVoice.kt` | 小慧的離線聲音:sherpa-onnx + Matcha 中文女聲 + vocos,第一次用時下載模型(約 130MB) |
| `tools/localcheck/check.sh` | 雲端環境的快速檢查(編譯 + 純計算測試),見第 8 節 |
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

**立體加強**(已刪除:2.0.198 使用者說轉頭回來後畫面會跑偏,要求刪除 VR180 / 魚眼的立體加強;下面是當時的做法,比對程式留給近景保護用)
- `renderer.stereoBoost`(VR 設定「立體加強」關 / 中 = 0.5,pref `m{模式}_sboost`,在 `halfSphereSettings`);`boostGate` 由 `autoAdjust` 設(不是網頁紅點)
- 約 250ms:兩眼各畫成 160×160 讀回(`updateBoost`),複製後丟 `sbExec` 背景執行緒 `StereoBoost.update`:20×20 格,每格 12×12 去平均 SAD 在同一列 ±10% 搜尋,紋理太少 / 不唯一(最好 > 次好 × 0.8)不採用,拋物線小數;最遠 = 85% 分位數,rel = 視差 − 最遠(≤ 0,最多 −5%);有權重模糊補洞;時間平滑。算完 `sbDirty`,下一格 `uploadBoost`(灰階 0.5 + rel × 5)
- 著色器:`uv.x += uShift × (地圖 − 0.5)`,`uShift = side × (−0.5 × stereoBoost / 5)` → 左眼 +a·d/2、右眼 −a·d/2,視差變 (1+a) 倍。和偽 3D 共用材質位置 7、不同材質
- 測試 `StereoBoostTest`(近的方塊變負、背景 0;平坦不加強)。WebGL 驗證過左眼近處往右、右眼往左
- 面板資訊列 `menu.extraInfo` 顯示「偽3D xx%」/「立體加強 xx%」(`pseudoLevel` / `boostLevel`)
- 畫質加強「強」= uEnh 0.22 + 清晰感 uClar 0.3(和 2.5 像素外四點平均比,每點最多 ±0.04,亮 / 暗處少做);偽 3D「強」0.016、`SLOPE` 0.4

**近景保護**(VR180 / 魚眼,2026-12-21;使用者:VR180 / 魚眼有些影片稍微雙影、人物貼很近時雙影,立體加強沒開;選方案 B)
- `renderer.nearGuard`(VR 設定「近景保護」關 / 中 0.5 / 強 0.75,**預設中**;pref `m{模式}_nguard`,在 `halfSphereSettings`)、`nearComfortDeg`(中 3 度 / 強 2 度)
- 用 `StereoBoost` 的兩眼比對(`boostGate`)。`MAX_REL` 改 0.1(= 搜尋範圍 ±10%,才量得到很近的東西)
- 每格額外視差 `StereoBoost.extra(v, guard, comfort)` = − guard × min(0, v + comfort);comfort = 舒適度數 ÷ 單眼視角(VR180 180、魚眼 190 / 網站視角)。地圖改存 0.5 + 額外視差 × 10,`sbShift` 固定 −0.05(左眼 +E/2、右眼 −E/2,和原本立體加強同一個方向公式)
- 面板資訊列:「近景保護 拉回 x度」(`nearPullDeg` ≥ 0.5)或「近景保護 待命」
- 使用者回報(2026-12-21):近景保護有作用、雙影有改善
- 沒有做:整體往後推(遠景會超過無限遠、眼睛要往外分開,較不舒服)。測試 `StereoBoostTest.nearGuardPullsBack`
- **待使用者實測**:近拍人物雙影有沒有改善、人物邊緣有沒有扭曲 / 背景被拖動、頭暈;資訊列的度數。改善不夠 → 調強或降低舒適度數;扭曲明顯 → 降低拉回比例

**畫質加強**(VrRenderer FS_180,2.0.192)
- 只在球面模式(VR180 / 魚眼 / 360):`renderer.enhance`(VR 設定「畫質加強」關 / 淡 0.09 / 中 0.16;pref `m{模式}_enh`;在 `sphereSettings`)
- 著色器 `look()`:uEnh > 0 時用 `enhance()` = Catmull-Rom 五次取樣放大 + 依上下左右亮度梯度沿邊緣方向取兩點混 30%(抹鋸齒)+ CAS 式自適應銳利化(只算亮度,避免彩色鑲邊)。約 11 次取樣 / 像素;`tap()` 限制在這隻眼的來源範圍內;`uTexel` = 1/srcW、1/srcH
- 亮度差 mx−mn 在 0.02~0.06 以下逐漸不銳化(`smoothstep`),平坦暗部的壓縮雜訊不放大
- 在 Chromium WebGL1 驗證過著色器能編譯、1080p 等比例放大時文字邊緣變利、沒有彩色鑲邊;手機上的發熱 / 幀率要使用者實測

**偽 3D(2D 轉立體)**(`PseudoDepth.kt` + VrRenderer,2.0.191)
- 只用在平面 2D(影片全螢幕、不是網頁紅點)和電影院:`renderer.pseudoGate` 由 `autoAdjust` 設;強度 `renderer.pseudo3d`(VR 設定「偽3D」關 / 淡 0.004 / 中 0.008,佔影片寬度;pref `m{模式}_p3d`;只在 `flat2dSettings` 和 `curveSettings`)
- 約 150ms 一次:影片縮成 128×72 讀回 → 每格(32×18)平均拉普拉斯清晰度 → 以 10% / 90% 分位數正規化 → 半徑 2 格模糊三次 → 加 25% 下面較近的坡度 → 平均移回 0.5 → 時間平滑(每次 35%)。黑邊 / 暗平格子不算
- Smart bypass:`strength` = (p90−p10)/(p90+2) 在 0.6~0.9 之間對應 0~1,p90 < 3(全黑)為 0;著色器 shift = 強度 × strength
- 著色器 FS / FS_CURVE:`uv.x += uShift * (depth(uv) − 0.5)`,左眼 uShift 負(近的東西在左眼往右 = 浮出螢幕);景深圖是 32×18 灰階材質,固定在材質位置 7
- 測試 `PseudoDepthTest`(特寫散景會開、中間比較近;全清楚 / 全黑不開;平均 0.5)

**藍牙拍照遙控器**(MainActivity「藍牙拍照遙控器」區塊,2.0.181;使用者有 AB Shutter 類兩顆按鈕的,大顆 iOS、小顆 Android)
- 使用者的遙控器:大顆 = 音量+、小顆 = Enter;一按就送出按下 + 放開(分不出按住);小米 9 上 `InputDevice.isExternal` 是 false(2.0.181 因此完全沒反應、還會調音量)→ 2.0.186 `isRemoteDevice` 改看裝置名稱:不是 `builtInKeys`(gpio / pon / qpnp / touch / fingerprint…)就算遙控器,設定時記下名稱 prefs `remoteName`
- `dispatchKeyEvent`:VR 中、按鍵 = prefs `remoteBig`(預設音量+)/ `remoteSmall`(預設 Enter)才攔。2.0.186 還要 `isRemoteDevice`,使用者回報 VR 中小顆連按兩下 = 暫停又播放(沒攔到,Enter 跑到 onKeyDown 的 onSelect)→ 2.0.188 `isRemoteKey`:Enter / 非音量的小顆鍵一律攔;音量+ 除非裝置名稱是 `builtInKeys`(手機本身)也攔(VR 中手機在盒子裡,按不到自己的音量鍵)。不在 VR 不攔(Enter 可能讓系統叫出螢幕鍵盤)
- (舊,2.0.190 以前)大顆一下 = `remoteClick`(= 拍盒子兩下 `onBoxDoubleTap`,用按下那一刻的紅點,立即);小顆一下 = `remotePanel`(叫出 / 收起面板;網頁紅點模式叫出網頁工具列,等 0.4 秒看有沒有第二下);**小顆連按兩下 = 置中**。兩顆送同一種:一下點選、兩下面板、三下置中(`REMOTE_TAP_MS` 400)。能真的按住的遙控器:按住 1 秒也置中
- (按法仍有效,但「停 0.3 秒才判斷」已被下面「遙控器立刻動作」取代)**2.0.194 按法(使用者重新指定)**(`onRemotePress` / `flushRemote` / `remoteHoldStep`):按鍵先放進 `remoteSeq`,停 `REMOTE_WAIT_MS` 0.3 秒才判斷;同一顆很快連三下以上 = 按住(`remoteHoldKey`,隔 0.6 秒沒新的一下算放開)。**大顆一下 = 點選、大顆按住 = 每 0.5 秒快轉 10 秒;小顆一下 = 置中、小顆按住 = 叫出 / 收起面板**。遙控器叫出的面板頭轉離面板(紅點超出面板寬 20% / 高 25%)0.5 秒自動收起(`menuOutSince`)。2.0.191 的「先大後小 = 回網頁」「小顆按住 = 小慧」使用者說不好辨別,拿掉了。一般鍵盤按住送的重複「按下」也算一下一下
- 遙控器叫出的面板 `menuByButton`:不用低頭,紅點上下以叫出時的低頭角度 `menuTiltRef` 為中心;頭轉離面板 0.5 秒自動收起(2.0.194)
- 設定頁的「藍牙拍照遙控器」設定 / 測試頁(`showRemoteSetup`、`keyLog`)2.0.190 拿掉(使用者:設定裡沒作用;用預設對應就正確)。程式在 commit 3c98891
- 遙控器沒有感應器,不能追蹤位置 / 方向;用頭指、按鈕點(和 Cardboard 第二代一樣)

**拍盒子兩下**(MainActivity `detectKnock`)
- 加速度尖峰兩次、間隔 0.12~0.6 秒;靈敏度 `KNOCK_LEVELS = 2.5 / 4 / 6`(高 / 中 / 低)
- 點選用「第一下之前」的紅點位置(拍的時候手機會晃)

**VR 網頁紅點**(MainActivity)
- `WEB_EDGE = 0.05`:紅點貼到最邊緣、停 0.35 秒才捲動 / 平移;左右邊緣拍兩下 = 縮小 / 放大,但只在 `WEB_ZOOM_EDGE` 0.03 內、而且不在最下面 20%(`WEB_ZOOM_MAX_Y`,影片右下角的全螢幕按鈕要點得到;2.0.198)
- 我的最愛(`VrMenu.drawFavorites`)畫的時候沒有依躺姿上下翻,`hitTest` 的 favPage 也改用畫面上的 y(以前用 `yOf` 翻過,躺著時上下相反;2.0.198)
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
  - 「對齊線(nonius)」測試不做:有兩眼共看的框時,調間距框和線一起動、永遠對齊,量不到東西;沒有共看的框就是上面那個會被騙的舊測法(已向使用者說明)。小米 9 + 68mm 鏡片理論值約 −0.04,使用者印象中測出 −0.1 多,可能是系統回報的螢幕 dpi 不準 → 提過「信用卡量螢幕尺寸」,未做
- 步驟:放正手機(中間白線)→ 左右間距(只給左眼)→ **左右間距比較**(`STEP_PICK`,2026-12-21 使用者選「比較選擇」:兩眼同一張格子圖,`pickTicker` 每 `PICK_SHOW_MS` 2.5 秒輪流 1 = 目前 − 差距 / 2 = 目前 + 差距 / 一樣;拍兩下 `pickChoose` 選拍第一下時顯示的那個,差距減半,`PICK_ROUNDS` 5 輪,第一輪 `PICK_FIRST_STEP` 0.032)→ 鏡片校正 `k` → 中間空隙 `gapFlat/gapSphere` → 畫面大小 `zoom`(「VR視野」一排紅圓的測試使用者看不出差別,已拿掉,程式還留著 `STEP_FOV`)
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

**DeoVR JSON / deeplink**(`DeoVr.fetchJson / parseJson / infoFromJson`,2.0.172;格式見 deovr.com/app/doc)
- 很多 VR 影片網站有「用 DeoVR 開啟」:`deovr://https://網站/xxx.json`。`WebPresentation.onDeoVrLink` 攔下 → 背景讀 JSON(帶 cookie)
- 一部影片(encodings[].videoSources[{resolution,url}]、screenType flat/dome/sphere/fisheye/mkx200/mkx220/rf52、stereoMode sbs/tb/off、is3d)→ 換成 DeoVr.Info → `playDeoVr`(和 deovr.com 網頁同一條路:App 播放器 + 自動模式)
- 清單(scenes[].list[],每部可能只有 title / thumbnailUrl / videoLength / video_url)→ `assets/deovrlist.html#資料`(大縮圖、大字;點 = `vrweb://deovr編號`),點了再讀那部的 JSON
- 用 android.util.JsonReader 邊讀邊解析,清單最多 `MAX_ITEMS = 300` 部(deovr.com/deovr 有 5 萬部、13MB:0.3 秒、約 20MB 記憶體)。`DeoVrJsonTest`
- 冒充 DeoVR App 的 User-Agent 去讀 deovr.com 的影片 JSON 不做(deovr.com 的影片 JSON 用一般瀏覽器身分會回 410)

**網頁被系統關掉**(`onWebCrashed`,2.0.172):使用者的閃退紀錄 4 筆都是 VR=false、直式,2 筆在空白頁 → 多半是 App 在背景時系統先關掉網頁(正常)。現在:空白頁被關 → 不記錄;App 在背景 → 不記錄、不提示,`pendingRecover` 等 onResume 再載入;重新載入時接回影片位置(tick 每 5 秒 `rememberVideoPos`)

**魚眼模式**(`MODE_FISHEYE = 6`,FS_180 的 `uFish` 分支,等距魚眼):`VrRenderer.viewAngle` = 網站的視角,0 = 不知道(VR180 用 180、魚眼用 190);`isHalfSphere` = VR180 或魚眼(左右切開、自動對齊)

**擋廣告**(`AdBlock.kt`,prefs `adBlock` 預設開,YouTube 不處理)
- `shouldInterceptRequest` 擋廣告網域(清單在 `AdBlock.HOSTS`,網友回報擋不到時加網域);`shouldOverrideUrlLoading` 擋跳到廣告網站
- 每個網頁和框架一開始注入 `AdBlock.SCRIPT`:`window.open` 失效、藏浮動小框(影片播放中不掃)、每 1.5 秒找「跳過廣告」按鈕點下;主畫面另由 App 用真的點擊按(`tapSkipButton`)

**影片在嵌入框架(iframe)/ 影子元件裡**(`WebPresentation.VIDEO_AGENT`,2.0.167):使用者回報有網站(黃果短劇 duanju.one)面板沒有進度條、快進 10 秒沒用、拍兩下會叫出網站自己的按鈕列(= 找不到影片、改成點畫面中央)。evaluateJavascript 只跑在最外層,播放器在別的網域的框架裡就找不到 `<video>`
- 每個網頁和框架一開始放 `VIDEO_AGENT`(addDocumentStartJavaScript,全部網域):`__vrFind()` 也找影子元件(沒有一般 video 時每 5 秒掃一次);框架裡有影片就每秒 postMessage 給最外層(秒數、長度、暫停、大小),收到指令(toggle / play / pause / seekBy / seekTo / speed)就照做、馬上再回報;最外層記住播放中 / 最大的那個框架,`__vrKid()`(3 秒內的回報)、`__vrSend()`
- `videoStatus / seekBy / seekTo / play / togglePlay / pauseAll / setSpeed` 主網頁沒有影片時改用框架;`videoRect`(VR 畫面裁切)、`endGuard`(播完選單)還是只看主網頁(全螢幕時沒影響)
- 本機測試:Playwright 兩個假網域(主網頁 + 框架)+ ffmpeg 做的測試影片;假網站要支援 Range 才能跳轉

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
- 只告訴她影片標題和播放時間;**2.0.179 起也送畫面**(使用者要求,設定「小慧看畫面」prefs `compSee` 預設開):說完話時 `grabFrame` → `VrRenderer.frameRequest` 下一格 `captureFrame` 把影片範圍(左右3D 只取左眼)畫到 448 寬的 FBO 讀回 → JPEG 70 → 和這一句一起當 inlineData 送 Gemini(記下的對話只存文字);0.6 秒拿不到就只送文字。系統提示說附圖是「你們一起看到的畫面」,不要說圖片 / 截圖。免費方案算請求次數,圖只多用一點 token
- 使用者 2026-12 說「先暫定這樣,告一段落」:等他實際用一陣子再回報(位置、聲音、雜音)
- **2026-12-15 改版 2.0.173**(使用者:Gemini 語音太慢、不要字幕、拍兩下開始聽時要有提示):
  - 聲音預設 **離線女聲**(`OfflineVoice`:sherpa-onnx 2.0.4 + MeloTTS 中文 `csukuangfj/vits-melo-tts-zh_en` 的 model.int8.onnx,約 60MB,第一次用時從 huggingface.co 下載到 `filesDir/tts/melo`,之後不用網路;下載好之前用手機語音)。Gemini 的 6 個聲音仍可選(`CinemaMate.VOICES` 第一個是 `offline`,prefs `gfVoice` 預設 offline)
  - sherpa-onnx AAR 由 build.yml 從 huggingface.co(csukuangfj2/sherpa-onnx-libs)下載到 `app/libs`(.gitignore);`abiFilters` arm64-v8a、armeabi-v7a,`useLegacyPackaging = true`(原生程式壓縮放進 APK;不壓縮時 APK 約 65MB)。雲端開發環境可以讀 huggingface.co 的 API / 小檔,但大檔在 us.aws.cdn.hf.co 被擋 → 本機只用 sherpa-onnx 原始碼的 `kotlin-api/Tts.kt` 當替身檢查編譯
  - 字幕不畫了(`SHOW_CAPTION = false`,程式留著)。狀態 `onState`:聽你說話 = 震一下 + 畫面中央紅色麥克風(`drawCompIcon`)、想 = 三個點、說話 / 沒事 = 收起;非看不可的訊息(沒有金鑰、下載聲音)用 `notice` → 畫面中央短暫文字
  - 語音辨識先用手機離線辨識(`EXTRA_PREFER_OFFLINE`);沒有中文離線語言包 / 網路類錯誤(12、13、2、4)→ 記住 prefs `asrOnline` 改線上
  - 回答內容還是 Gemini 想(手機跑不動中文大模型),約 3 秒
  - 2.0.176(使用者:有震動和麥克風,但圖示要小一點、下面一點;回話要約 40 秒):圖示 `renderer.hudScale = 0.55`、`hudDown = 0.22`(其他訊息 / 倒數恢復 1、0);Gemini 記住快的模型 prefs `gfTextModel`(8 秒內成功)排第一,每個模型最多等 10 秒、總共 25 秒(原本每個 15 秒、沒記住,一個一個試);離線聲音 `speakOffline` 一句一句合成(`splitSentences`)用 AudioTrack 串流,第一句好就播;小慧出現時 `warmVoice` 先載入模型;設定「小慧回話速度紀錄」(prefs `gf_speed`,最近 10 次:想幾秒、聲音幾秒、試了哪些模型)
  - 2.0.177(使用者:回「Google 忙線中」、沒有聲音也沒替補):Gemini 失敗時小慧用說的(`failLine`,依錯誤:額度 / 斷線 / 忙 / 金鑰),失敗也記進速度紀錄(`recordFail`);全部模型 5xx 時等 1.5 秒再試一輪(還有 5 秒以上才試)
  - 2.0.178(使用者的速度紀錄:Gemini 想 0.9~2.3 秒,離線聲音第一句卻要 7.7~11.8 秒;MeloTTS 在小米 9 太慢):`OfflineVoice` 換成 **Matcha 中文女聲**(csukuangfj/matcha-icefall-zh-baker,model-steps-3.onnx + lexicon + tokens + date/phone/number.fst)+ **vocos-22khz-univ.onnx** 聲碼器(只在 github.com/k2-fsa/sherpa-onnx/releases/download/vocoder-models/,手機直接下載),共約 130MB,存 `filesDir/tts/matcha`,舊的 tts/melo 自動刪。官方 Raspberry Pi 4(4 執行緒)RTF:Melo 2.518、Matcha 0.391。第一句在第一個逗號就切(4 字以上)。Matcha baker 資料集是非商業用途(上架前要換)
  - 2.0.178 使用者試 Matcha:快了但「太人工」→ 自己切回 Gemini 聲音(紀錄:Gemini 想 1~5 秒、Gemini 聲音約 5 秒)。預設仍是離線,使用者的手機已選 Gemini
  - 使用者問能不能用手機上的「Muse AI」App(com.facebook.aura,Meta 2026-09 推出的個人 AI 助理):App 不能被別的 App 呼叫;Meta Model API 的 Muse Spark 要付費(每百萬 token 輸入 1.25 / 輸出 4.25 美元,每句約 0.002 美元)、只開放美國開發者 → 先繼續用 Gemini

**遙控器長按不再先多做一次**(2026-12-27;使用者:按一下變靈敏,但大顆長按會先暫停兩次才快轉、小顆長按會先置中兩次才出面板;取代下面「遙控器立刻動作」的判斷方式)
- 新檔 `RemoteKeys.kt`(純計算,測試 `RemoteKeysTest`):第一次長按時學遙控器的習慣,每個裝置名稱存 prefs `remoteHold:<名稱>`(-1 = 按住型,系統會重複送按下;> 0 = 連點型,第一下到第二個訊號的毫秒數)
- 按住型:放開才算按一下、按 0.4 秒算按住。連點型間隔 ≤ 250 毫秒:每一下等「間隔 + 60 毫秒」。間隔更長:按下立刻做,之後最多先做一次(大顆會還原播放狀態)
- 小顆的還原(`undoRecenter`)已刪除:還原看起來像置中兩次。使用者的遙控器是哪一型還不知道,**待回報**

**遙控器立刻動作**(2026-12-26,使用者:反應慢、置中不用 3 秒;取代下面 2.0.194 的「停 0.3 秒才判斷」)
- `onRemoteKey` 改在「按下」就算(以前「放開」);`remoteFirstPress` 第一下馬上做,`remoteUndo` 在發現是按住(0.3 秒內連三下)時還原:大顆再切一次播放 / 暫停、小顆 `undoRecenter` 恢復置中前的方向(`oldRef`)。小顆在面板開著時仍等 0.3 秒 + 倒數
- 面板的「置中」按鈕仍倒數 3 秒(看按鈕時頭是歪的,要時間轉回來)
**鏡片校正**:`LENS_MIN` -0.6 ~ `LENS_MAX` 1.5,顯示 ×100;面板上調的是每部影片(使用者用來修正上下變形的影片),盒子的 `k` 只由 VR 檢測改

**每部影片記住調整**(2026-12-26,參考 cardboard-vr180 的做法、程式自己寫)
- prefs `vadj` = {影片記號: {mode, m2_ipd…(和預設的差), t}},`MAX_ADJ` 300;開關 prefs `perVideo` 預設開。只有 ipd / fov / zoom / lens(`isPerVideo`),調整時寫到影片記錄、不動共用值;關掉就和以前一樣改全部
- 記號 `videoKey()`:本機 `L:`檔案位置、網頁 `W:`網址(YouTube 用 v)、DeoVR 播放器 `D:`影片網頁或片名(`deovrKey`,影片檔網址會變)
- `applyVideoMode`:有記錄用記錄的模式,沒有就 `detectByAspect`;進 VR 時和 VR 中換影片時(tick,`modeDoneKey`)都會做,找不到影片最多試 10 次。`setMode` 不再寫 prefs `mode`,只有 `chooseMode`(面板選)寫,且 2D / 電影院才當成之後的預設
**影片格式**(`VideoFormat.kt`,只用在我的影片;網頁影片仍只看比例):MP4 標記(V2 st3d / sv3d、V1 uuid XML)→ 檔名 → 2:1 的畫面(左右像 = VR180、最左最右接得起來 = 360)→ 比例。結果存 `vmeta` 第 4、5 欄。測試 `VideoFormatTest`
- `MODE_360 = 7`(單眼 360,`isSphere`);DeoVR 單眼 360 也改用 App 播放器
**鏡片校正第二項**:`uK` 改 vec2(k1, k2),`1 + (k1 + k2·s)·s`;`renderer.distortion2`、prefs `k2`(預設 0 = 和以前一樣),只在 VR 檢測的 `STEP_EDGE` 調,不在 VR 設定頁
**面板位置與角度**(2026-12-26,使用者:為了看影片往上 / 往下置中後,面板越來越遠;按鈕太多要兩排)
- `VrMenu`:`HEIGHT` 0.44、離邊緣 `EDGE` 0.07、點陣圖 H 544、按鈕兩排(`ROW_H` 146,陣列前一半在靠中間那排);`SIT_OPEN` 35 度(空中遊覽 45)、`LIE_OPEN` 27 度(2.0.203 是 20 / 17,使用者說太低;空中遊覽 28),關閉 = 打開 × 0.7
- `centerDown` = 目前正前方比「進 VR 後第一次置中」(`needBase` / `baseU`)往下移多少;往面板方向移過的角度從 `openAt` 扣掉,最少 `OPEN_MIN` 18 度
- **待使用者實測**:會不會太容易誤叫出面板(低頭 35 度)→ 調 `SIT_OPEN`;面板會不會擋太多畫面 → 調 `EDGE` / `HEIGHT`

**介面健檢改版**(2026-12-21,見 [UI_REVIEW.md](UI_REVIEW.md);除了 C1 起始頁大按鈕,其他都做了)
- 字級統一在 `Hud.SP_TITLE / SP_BODY / SP_SUB`(手機,sp)和 `Hud.VR_TEXT / VR_INFO / VR_INFO_SMALL`(VR 面板點陣圖像素);`Hud.DIM` 改 #8296AC
- VR 設定頁固定兩欄 × 4 排,超過 8 項分頁(每頁 7 項 + `BTN_SET_PAGE`「下一頁」),`menu.setPage` 打開設定頁時歸 0;設定項目的 id 仍是全域的 `SET_MINUS + 2i`
- 資訊列左右兩段;`menu.infoText`(空中遊覽)仍置中
- 我的影片接著播:`rememberVideoPos` 每 5 秒 → `saveVideoPos` 存 prefs `vpos`(檔案位置 → [秒數, 長度]),清單點了 `playVideo(uri, 名稱, 秒數)`;剩最後 10 秒 / 2% 內算看完,從頭播。首頁的「繼續觀看」2.0.201 做、2026-12-23 使用者說多餘(網頁重開本來就停在上次的地方)→ 刪除,首頁剩三張卡片
- 首頁底部遙控器狀態 `remoteConnected()`:Android 11 以下用 `BluetoothAdapter.getProfileConnectionState(4 = HID_HOST)`(權限 BLUETOOTH,maxSdk 30,不跳詢問);12 以上看輸入裝置。`remoteTicker` 每 2 秒更新。2.0.201 只看輸入裝置名稱(`isRemoteDevice`),使用者遙控器沒開也顯示已連線(小米 9 有內建裝置的名稱不在 `builtInKeys`,是哪一個還不知道)。別的藍牙鍵盤連著也會算已連線
- 我的影片:縮圖 `filesDir/thumbs/<hash>.jpg`、資料 prefs `vmeta`(檔案位置 → [寬, 高, 秒]),`MediaMetadataRetriever` 在 `thumbExec` 背景讀;3D / VR 只取左半(或上半)
- `toast()` 在非 VR 時改成 `bigNotice`(decorView 下方的大字框,3.5 秒);VR 中仍是系統提示
- 設定列 `child(名稱, 值, 說明)`:仍是 Button(StartupTest 用文字開頭找「▸ VR 與畫面」「VR 檢測」)
- **待使用者實測**:VR 面板字大小 / 設定分頁好不好用、我的影片縮圖速度、我的影片接著播是否接得上、遙控器狀態對不對

**網址列**:收起時右上角有三條線圖示(`barButton`,原本是文字「≡」);叫出後網頁再往下捲 40px 以上才收起

**VR 中的亮度**(`applyVrBrightness`,2.0.190;使用者:長時間高亮度傷眼):設定「螢幕亮度 → VR 中的亮度」滑桿(拖動時即時預覽),prefs `vrBright` -1 = 跟手機設定(預設)/ 1~100%;`setVr` 時用 `window.attributes.screenBrightness` 套用,離開 VR 恢復(不改系統設定)。使用者的手機:自動亮度關、手動亮度滑桿約 18%

**設定頁分類**(`showSettings`,2.0.189;使用者說欄位太多;2.0.194 點開分類後捲到那一類 `settingsFocus`、重畫保持位置 `settingsScroll`):7 類 `section`(VR 與畫面 / 操作方式 / 網頁與影片 / 空中遊覽 / 電影院陪看 / 螢幕亮度 / 其他),點一下展開 / 收起,一次只開一類(`settingsOpen`),子項目 `child` 縮排、字小一點;改了設定重畫時同一類保持展開。StartupTest 先點「▸ VR 與畫面」再點「VR 檢測」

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
- **用手控制(手勢,MediaPipe 手部辨識)**:2.0.154~2.0.165 試作,2.0.166 刪除。使用者說「沒有多大用處,可能還沒有藍牙操控靈敏跟方便」。程式在 commit 8d0b5e9(刪除前最後一版),要找回來:`git show 8d0b5e9:app/src/main/java/com/cck/vrweb/HandTracker.kt` 等(HandTracker / HandGesture / HandTest / assets/handtest.html、MainActivity「VR 中用手操作」區塊)。做過的與心得:
  - 手勢測試頁(網頁版 MediaPipe):小米 9 每秒 20~28 次、每次 33 毫秒;捏點圓圈 6/6;1 分多鐘電池 +1 度。小米 9 的 117 度廣角**不開放給 App**(只有主鏡頭水平 68 度),手到鏡頭邊角、手掌不完整就辨識不到
  - 捏的判斷:拇指尖到食指尖 ÷ 手掌長 < 0.30、食指伸出、拇指碰的是指尖不是指節、停 0.1 秒,用 MediaPipe 的 3D 座標 → 握拳不會被當成捏
  - VR180 用手操作(原生 MediaPipe tasks-vision 0.10.14、App 內建模型、APK 變 33MB):紅點位置試過兩指中間(亂跑)、拇指尖(握手時移動)、手掌中心(擋在手裡)、手把前端;手的樣子試過發光手(突兀)和鏡頭剪下的真實的手(顏色不對),使用者覺得發光手較好;鏡頭跟著頭轉,要用感應器扣掉頭的轉動;疊加層兩眼同位置會雙影,要放到約 0.6 公尺;隨時偵測手機會燙 → 改成面板「手開 / 手關」;可顯示兩隻手
  - 結論:手機鏡頭在 VR 盒子裡視野窄、手要一直舉著、紅點不夠穩,不如藍牙手把
- **陀螺儀漂移校正、轉頭延遲預測**:2.0.169 試作(參考 sinnoken/cardboard-vr180),2.0.174 刪除。小米 9 平放量到每分鐘 0 度(遊戲用旋轉向量靜止時自己會校正);延遲預測在 VR180 看不出差別(App 自己畫,延遲本來就小)。熱氣球導覽轉頭會拖,是 3D 地圖網頁畫一張要比較久,不是感應器;提過「時間扭曲」(新畫面還沒好之前先把上一張依頭轉的角度移過去),使用者說先不要。程式在 commit 0ff94a4(HeadFilter.kt、設定頁兩項)
- **遙控器「先大後小 = 回網頁」、「小顆按住 = 跟小慧說話」**:2.0.191 做、2.0.194 拿掉(使用者:不好辨別)
- **偽 3D 用在 VR180**:VR180 本來就是真立體,疊偽 3D 會打架 → 改做「立體加強」(用真實視差放大)
- **自動選 4K / 6K 畫質 + 卡頓階梯式降級、偽裝電腦版瀏覽器拿 4K、解析 m3u8 / mpd 清單**(使用者轉貼的 AI 建議):使用者的網路撐不住 4K(會走走停停),決定**不做**;大部分網站播放器在網頁裡,App 也插手不了(只有 DeoVR 這類 App 播放器可以)。之前偽裝 DeoVR App 的 User-Agent 被安全規則擋過
- **單色背景影片去背 / 簡易 MR(人物出現在自己的房間)**:2026-12-27 討論後決定不做(沒有寫程式)。
  - 去背放黑底或換 360 場景:使用者的影片本來就是全黑背景、有立體感、轉頭有反應,等於在看 VR180,沒有特別
  - 後鏡頭拍真實房間當背景、黑色變透明:人物有坐、有站、有躺,對不上家裡的家具,又沒有影子、光線和拍攝高度不同,會像貼上去;黑頭髮、黑衣服也會跟著變透明;小米 9 鏡頭水平只有 68 度。換 MR 眼鏡放同樣的影片也有一樣的問題
  - 結論:黑底影片照 VR180 看;想要「人在現場」就找實景拍攝的 VR180
- **即時 3D 庭院 / 預先算好的 3D 場景影片**:2026-12-27 討論後決定不做(沒有寫程式)。
  - 起因:使用者看了「8款VR觀影+旅行」介紹影片(youtu.be/bl6UbKRBXVY),想要 BRINK Traveler、Nature Treks VR 那種場景
  - 即時畫:小米 9 只能做到像動畫的簡單畫面,使用者:「沒有那麼精緻就沒有真實感」;又只有轉頭(3DoF),不能走近、探頭
  - 雲端先算好(Colab / Blender)再當 VR180 播:還是「另外一支影片」,不能互動,算圖又很久;免費 Colab 也不能即時串流
  - 結論:小米 9 專心看 VR180 / 360 / 電影院;想要「人在現場」要換 VR 眼鏡(已建議先試戴 Quest,使用者還沒決定)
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
- 首頁「編輯旅程」(自己拍的旅行影片 + 註解):尚未做;首頁那一格已拿掉,要做時再加回來
- 小慧:如果使用者覺得設定頁調位置不方便,可做「戴著盒子拍盒子調大小」;語音結尾雜音偶爾還有(已切尾端底噪)
- 上架 Google Play 前必須處理的事:見 [VERSIONS.md](VERSIONS.md) 最後一段

### 2026-12 這一輪:已做、等使用者實測回報
- 2.0.148~150 回到網頁卡住 → 自動重新整理(`restoreWebLayout`);使用者回報 2.0.149 還會卡,2.0.150 改成也偵測 canvas / 框架,**尚未回報結果**
- 2.0.149 播放停頓(查詢變慢)→ 使用者說「有比較少」;VR180 自動對齊 → 「舒服多了」
- 2.0.149 擋廣告 → 尚未回報(擋不到就把網域加進 `AdBlock.HOSTS`)
- 2.0.151 VR 網頁工具列 → 尚未回報(1.5 秒是否合適、網頁內區塊捲動的網站會不會誤叫出)
- 2.0.152 DeoVR 改用 App 播放器 + 魚眼模式 → 尚未回報;測試網址 deovr.com/0skqn4(左右 190 度攤平,VR180)。魚眼數學是等距魚眼,沒有實機驗證過
- 如果停頓還是有:下一步是 VR 中的「檢測資訊」(App 畫面卡頓、影片掉格、已載入秒數),當時提過、還沒做

### 2026-12-27~31 這一輪(2.0.207)——新對話從這裡接
**已做、等使用者實測回報**
- **2.0.207 遙控器長按**(`RemoteKeys.kt`,見第 4 節):使用者回報 2.0.204 按一下變靈敏,但大顆長按會先暫停兩次才快轉、小顆會先置中兩次才出面板 → 改成記住遙控器的長按習慣。單元測試和 CI 通過,**實機還沒回報**。要問:先長按一次讓它學,之後長按前面還有沒有多做動作(0 / 1 / 2 次)、按一下有沒有變慢。之後的版本號只是文件更新,程式和 2.0.207 相同
- 2.0.197~2.0.204 還沒回報的項目見下一段

**決定不做**(原因見第 5 節):單色背景去背 / 簡易 MR、即時 3D 庭院 / 預先算好的 3D 場景

**提過、使用者還沒決定 / 沒回報**
- 想要「人在現場」的真實感:建議先試戴 Quest(特別試 BRINK Traveler)。2026-11 查到台灣 Quest 3S 128GB 約 13,000 元、Quest 3 512GB 約 24,000 元;我們的 App 不能直接在 Quest 上照樣用
- 手機上類似 Nature Treks 的 App:建議只試「VR Forest Relaxation 3」(Granddesign),不夠真實就不用再找(沒有實際試過)

**ReVanced(YouTube 無廣告,和這個 App 無關,幫使用者排除問題)**
- 決定:不自己寫類似的(要一直跟著 YouTube 改版);我們的 App 擋廣告維持不處理 YouTube
- 裝在另一支手機 **OPPO A72**(CPH2067、ColorOS 11.1、Android 11、記憶體 4GB)
- 最後一張截圖:卡在「修補中 5/6」、「儲存中 0/2」= APK 還沒做出來,所以按「安裝」沒反應;跳出去程式被系統關掉就要重跑。畫面只列出 5 個小功能,沒看到去廣告和 GmsCore support(推測沒選到),卡住推測是記憶體不足,都還沒證實
- 已建議:重開機 → 設定開「在另一個程序執行修補」→ 修補選項按重設、確認有 Video ads 和 GmsCore support → 等「儲存中 2/2」→ 先按左下磁片存 APK 再安裝;或**在小米 9 上修補、存成 APK 傳到 OPPO 安裝**。再卡住就請使用者傳紀錄(磁片右邊的圖示)最後幾行

**環境**
- 雲端環境已允許 `www.youtube.com`、`i.ytimg.com`(2026-12-27 使用者同意):可查影片標題(oembed)和縮圖(`i.ytimg.com/vi/<id>/hqdefault.jpg`、`hq1~3.jpg`);影片內容和說明被 YouTube 登入驗證擋住,看不到
- 使用者傳過的影片:`C2PAGCYps7Q` = Owls VR 的 VR180 ASMR 預覽(黑底);`bl6UbKRBXVY` = 「8款VR觀影+旅行」介紹(認出 Skybox、HereSphere、DeoVR、Google Earth VR、BRINK Traveler、Nature Treks VR、National Geographic Explore VR)

### 2026-12-21~27 這一輪(2.0.197~2.0.204)
**使用者已回報**
- 近景保護:有作用,雙影有改善(維持預設「中」)
- 2.0.203 躺平抬頭 20 度就叫出面板太低 → 2.0.204 改 27 度
- 首頁「繼續觀看」多餘 → 已刪;遙控器沒開卻顯示已連線 → 2.0.202 改用系統藍牙狀態
- 遙控器藍燈一直閃 / 反應慢:可能是電池,原本 CR2032,使用者買了 CR2025(同 3V、薄 0.7mm,可能接觸不良;建議下次買 CR2032)

**已做、等使用者實測回報**
- 2.0.204:遙控器按下立刻動作、小顆立刻置中(按住快轉 / 叫出面板還正不正常);鏡片校正 -60~+150 而且只記在這部影片;躺平 27 度
- 2.0.203:面板兩排、靠中間、置中後不再越來越遠(會不會誤叫出、會不會擋太多);每部影片記住調整;我的影片格式判斷和「360」模式;VR 檢測的「鏡片校正(邊緣)」
- 2.0.202:首頁遙控器狀態、我的影片接著播 / 看完從頭播
- 2.0.201:介面健檢改版(面板字大小、設定分頁、縮圖)
- 2.0.199:VR 檢測「左右間距比較」準不準
- 「轉頭回來後畫面會移動 / 跑偏」:刪除立體加強後使用者沒再提;如果還有,先請使用者關掉近景保護比較(同一套兩眼比對),再懷疑陀螺儀校正
- 使用者用鏡片校正修「上下變形」的影片:可能其實是模式不對(VR180 / 魚眼),請使用者先切換模式試;還沒有拿到是哪些影片

**提過、還沒決定 / 沒做**
- **人物出現在面前(去背影片)**:2026-12-27 決定不做,原因見第 5 節
- **Muse AI(Meta)分工**:建議使用者用它做圖(小慧照片、360 場景、圖示)、做短片(綠幕人物)、查我打不開的網站;**不要讓它改這個專案的程式**。兩邊不能直接連線,檔案由使用者傳
- 量螢幕尺寸(信用卡):小米 9 + 68mm 鏡片理論值約 -0.04,使用者印象中測出 -0.1 多,系統回報的 dpi 可能不準
- 上下自動對齊(兩眼上下錯位):遠景也雙影時再考慮

**使用者想看的 VR 內容**(古裝 / 互動劇;查過沒有「免費 + 古裝 + 互動」又能用手機盒子看的)
- 使用者參考的影片 youtu.be/lKQMqI3OXfk:PICO TV 的 AI 立體古裝短劇 + 4D 高斯人物(PICO 專屬;小米 9 跑不動、App 不支援 WebXR)
- DeoVR 免費古風歌舞 / 功夫 VR180(2026-12-25 查過不用登入):deovr.com/rx06bb 大唐霓裳舞、83wee8 夢回大唐、udewjc 功夫雜技、44fl6x 宮廷音樂、30yk8j 秦腔、ccgvuk 鄉村戲曲
- YouTube 360:Special Delivery `XiDRZfeL_hc`、Pearl `WqCH4DNQBUA`、HELP `G-XZhKqQAHU`;Hami Video VR館影劇 hamivideo.hinet.net(免費的有《當鯨魚游上沙灘》,App 能不能播還沒試)
- 雲端環境連不到 hamivideo.hinet.net、apps.apple.com;WebSearch 可以查

### 2026-12-17~19 這一輪:已做、等使用者實測回報
- 2.0.191 偽 3D(平面 2D 影片全螢幕 / 電影院):使用者說「有一點效果,但不明顯」→ 2.0.195 加「強」(中的 2 倍)、下面較近的比例 0.25 → 0.4。下一步看面板資訊列的「偽3D xx%」:常常很低 = 被自動減弱(smart bypass 太嚴,可放寬 `PseudoDepth` 的 contrast 門檻 0.6~0.9);100% 還不明顯 = 再加大錯開量
- 2.0.192~193 畫質加強(VR180 / 魚眼 / 360):使用者:「中」有一點效果、沒發燙 → 2.0.195 加「強」(更銳利 + 清晰感)。待回報有沒有黑邊、是否要把預設改成「淡 / 中」(原本說實測不燙再改)
- 2.0.195 立體加強:使用者說轉頭回來後畫面會跑偏 → 2.0.198 刪除
- 2.0.194 遙控器新按法(大顆一下點選 / 按住快轉;小顆一下置中 / 按住面板、轉頭自動收起)、設定頁點開分類停在那一類:待回報。按住快轉靠「很快連三下」判斷,如果使用者遙控器按住時的連點比 0.3 秒慢,要調 `REMOTE_WAIT_MS` / `REMOTE_HOLD_GAP_MS`
- 提醒過使用者:VR180 立體感偏弱可以先試把「VR視野」調小幾度(視野設太大畫面被縮小、立體變扁)

### 手機記憶體不足(2026-12-19 討論,使用者說「先都不要改」)
- 使用者常看到**小米系統**的「應用記憶體不足」提示(不是 App 自己的 toast),想要一個功能鍵改善**整支手機**的背景執行,不只這個 App
- 說明過 Android 的限制:一般 App 只能 `ActivityManager.killBackgroundProcesses`(權限 KILL_BACKGROUND_PROCESSES,Android 11 還要 QUERY_ALL_PACKAGES 或 `<queries>` 才列得出其他 App)結束別的 App 的背景快取程序,有常駐服務的 App 會自己再起來;不能強制停止、不能限制別的 App 自啟動(只有系統能做)。真正有效的是小米設定:自啟動管理、省電策略(限制背景)、開發者選項「背景處理程序限制」
- 提過的方案(**未做**):「記憶體整理」功能鍵 = 顯示剩餘記憶體 + 一鍵結束其他 App 背景程序並顯示整理前後差多少 + 捷徑打開小米「清理加速 / 自啟動管理 / 省電策略」(各 MIUI 版本 intent 不同,要實測,打不開就開應用程式設定)+ 可選「進 VR 前自動整理」。上架 Google Play 時可能要拿掉
- 也提過只改善這個 App 的方案(**未做**):設定「其他」加記憶體檢查(App 各部分用量,低記憶體時寫進閃退紀錄)、App 到背景 `onTrimMemory` 時釋放畫面暫存 / 離線語音、網頁 `pauseTimers`;虛擬螢幕是正方形(直橫切換不重載),改接近畫面比例可省約 40% 畫面暫存但切換可能重排 / 重載;4K 畫質最吃記憶體(虛擬螢幕暫存 + Mipmap 複製)。還不知道使用者的畫質設定是哪一個。另外 `setRendererPriorityPolicy(IMPORTANT)` 讓網頁較不會被關,但系統會更早去關別的 App

### 討論過、還沒決定(使用者說「先詢問」)
- **用手控制**:2.0.166 已刪除(見第 5 節)
- **藍牙遊戲手把**:使用者覺得手把太麻煩(抬頭面板夠用)→ 改用藍牙拍照遙控器(見第 4 節)。有陀螺儀的手把(PS4/PS5、Joy-Con)要 Android 12 才讀得到感應器,小米 9 是 Android 11
- **VR 小遊戲**:不能玩現成 WebXR 網頁遊戲(WebView 不支援、會和 App 搶陀螺儀);建議在 App 內做(像空中遊覽一樣放首頁):打氣球(建議先做)、找東西、投籃、翻牌,只用轉頭 + 拍兩下(或手把)
- **去背(單色背景)影片**:2026-12-27 決定不做,原因見第 5 節
- **GitHub 參考**(2026-12-15 依星數由高往下看 VR / AR / WebXR / 360 / 2D 轉 3D / Cardboard 等主題,挑出對這個 App 有用的;授權:Apache = 可直接拿程式碼,GPL / 沒寫授權 = 只參考做法):
  - **sinnoken/cardboard-vr180**(沒寫授權,只參考;有繁體中文說明):Android 原生 VR180 + Cardboard 播放器,和這個 App 最像。值得學:藍牙手把對應(標準手把 + MOCUTE-052 單手控制器、按鍵測試頁)、陀螺儀平放 15 秒量漂移再抵銷、轉頭「延遲預測」、鏡片校正 k1 + k2 + 「螢幕到鏡片距離」(方格牆轉頭要像釘在牆上)、信用卡量螢幕尺寸、依檔名關鍵字 / 檔案球面標記 / 2:1 且 ≥3840 寬判斷 VR180、NAS(SMB)播放、每支影片自己的校正
  - **googlevr/cardboard**(Apache):Cardboard SDK 的鏡片變形模型(k1、k2 多項式 + 鏡片到螢幕距離)、預設眼鏡參數
  - **DeoVR 的 JSON / deeplink 格式**(deovr.com/app/doc;NeoXR-app/NeoXR 有用):很多 VR 影片網站提供 `deovr://…json` 連結或 JSON 清單(影片網址、畫質、screenType、stereoMode)。攔下這種連結就能用 App 播放器播,比現在解析 deovr.com 網頁通用
  - **google/spatial-media**(Apache):影片檔裡的 360 / VR180 球面標記規格 →「我的影片」可讀標記自動判斷格式(現在只看比例)
  - **steren/stereo-img**(Apache,網頁元件):VR180 照片、MPO、JPS、左右 / 上下立體照片、Pixel 深度照片 → 可做「我的照片」
  - **nagadomi/nunif(iw3)**:電腦上把 2D 影片轉成左右 3D(品質好);**Depth-Anything-V2 / depth-anything.cpp**:深度模型,小米 9 做影片即時轉換太慢,照片可以
  - **GoogleChrome/omnitone**(Apache):網頁 360 影片的空間音效(聲音跟著轉頭)
  - **AR 眼鏡**(XREAL 等,NeoXR、pocket-xr、mpv-android-vr):眼鏡接 USB-C 當外接螢幕;**小米 9 的 USB-C 不能輸出畫面,用不了**
  - **ARCore 6DoF**(ChristophGeske/ARCoreInsideOutTrackingGearVr、blaineam/Afterglow):用鏡頭讓頭前後左右移動也有反應;要盒子有鏡頭開口、會燙,長輩坐著用效益小
  - 3D / 遊戲:three.js、A-Frame、Babylon.js;WebXR 網頁:immersive-web/webxr-polyfill(用手機感應器 + Cardboard 畫面模擬 WebXR)
- **Hugging Face 參考**(2026-12-15 依讚數 / 下載數看;雲端環境已允許 huggingface.co):
  - 2D 轉 3D:Depth-Anything-V2 / V3、Video-Depth-Anything(深度)、TencentARC/StereoCrafter2(直接生成左右 3D 影片,要大顯卡)、apple/Sharp(一張照片 → 3D 高斯點雲,電腦跑)。**手機上用深度模型做 3D 照片以前試過(depth.onnx,commit f2349e3 刪除),效果不明顯** → 只建議在電腦上先轉好影片(iw3 / StereoCrafter2),App 當左右 3D 播
  - qualcomm/*:針對 Snapdragon 優化的模型(Depth-Anything-V2 518×518 在 8 Gen 1 約 73 毫秒、MiDaS-V2 256×256 約 4 毫秒,都是新一代晶片的 NPU;小米 9 的 855 慢很多、不一定能用 NPU)
  - 小慧的聲音 / 辨識:k2-fsa sherpa-onnx(Android 離線語音合成 / 辨識,有 APK;SenseVoice 中英日韓粵辨識)、hexgrad/Kokoro-82M(最熱門的小型 TTS,可用 sherpa-onnx 在手機跑)→ 可當 Gemini TTS 失敗時比手機語音自然的備用、或離線辨識。MediaTek-Research/Breeze-ASR-25/26(台灣華語辨識,whisper 大模型,手機跑不動)、BreezeBlue/Breeze-TTS-2(開源 TTS 第一名、中英、可複製聲音,但要 12GB 顯卡、權重非商用)
  - 繁中 / 台灣語言模型:Llama-3-Taiwan、Breeze-7B(太大,小米 9 跑不動);google/gemma-3n-E2B(手機用,6GB 記憶體很勉強)→ 小慧繼續用 Gemini
  - 360 全景生成:Insta360-Research/DiT360、FLUX / Qwen 360 全景 LoRA、Space jbilcke-hf/text-to-panorama → 可先生成幾張 360 背景(電影院環境、去背影片的場景)放進 App
  - Spaces 線上試:depth-anything/Depth-Anything-V2、enoky/2D-to-Stereo-3D(照片轉左右 3D)、jbilcke-hf/text-to-panorama

## 8. 開發時的檢查方式
- **最快的做法**:`tools/localcheck/check.sh [暫存資料夾]`(第一次下載約 145MB)= 用 Kotlin 1.9 規則編譯全部主程式 + 跑純計算測試;`Stubs.kt.txt` 是 androidx.webkit 的替身。新增純計算測試時把檔名加進腳本。下面兩條是它的原理
- push 後等 CI 約 4~5 分鐘,用背景指令輪詢;成功後查發佈版本名再告訴使用者版本號
- 本機沒有完整 Android 編譯環境:用 Kotlin 編譯器檢查能不能編譯。做法:`/opt/gradle-*/lib/kotlin-compiler-embeddable-*.jar`(Gradle 內附)+ Maven 的 `org.robolectric:android-all:11-robolectric-6757853`(repo.maven.apache.org,repo1 可能 429)+ 少量 androidx.webkit 替身檔(WebViewAssetLoader、WebViewFeature、WebViewCompat、ScriptHandler、WebSettingsCompat),`K2JVMCompiler -no-stdlib -cp android-all.jar:kotlin-stdlib.jar` 編 `app/src/main/java/com/cck/vrweb/*.kt`;**CI 是 Kotlin 1.9.24**,本機編譯器是 2.0,要加 `-language-version 1.9` 才抓得到舊版不支援的寫法(例如 LongArray 元素 `+=` Int)
- Kotlin `"""…"""` 字串裡的 `$R` 會被當成變數(Android 有 `R` 類別,編得過但內容錯),要寫 `${'$'}R`
- GitHub 編譯常被 Maven Central 限流(429):settings.gradle.kts 先用 Google 的鏡像站 maven-central.storage-download.googleapis.com;Robolectric 測試時自己下載的 android-all-instrumented 也用 `robolectric.dependency.repo.url` 指到鏡像站(app/build.gradle.kts);還是 429 就重跑一次
- 雲端環境的網路:已允許 deovr.com、www.deovr.com、huggingface.co、www.youtube.com、i.ytimg.com(其他網站被擋時要請使用者同意加入)
- 內建網頁:`python3 tools/check_pages.py`(CI 也會跑)
- 著色器(GLSL):可以用無頭 Chromium 的 WebGL(SwiftShader)編譯、畫測試圖檢查(手機是 GLSL ES 1.0,和 WebGL1 一樣;`flat` 是保留字,不能當變數名)。做法:用 Python 從 VrRenderer.kt 取出 `VS` 和 `TEX2D_HEAD + FS_180` 等常數字串,在 Playwright 頁面建 WebGL1 程式、上傳測試材質、畫圖存 PNG 看
- 純計算的類別(`PseudoDepth`、`StereoBoost`、`StereoDepth`)可以只用 junit 在本機跑:K2JVMCompiler 編主程式那個檔 + 測試檔,`java -cp …:junit.jar:hamcrest.jar org.junit.runner.JUnitCore <測試類別>`
- 真正的效果一定要請使用者在手機上試;改動前後都用繁體中文說明要怎麼測
