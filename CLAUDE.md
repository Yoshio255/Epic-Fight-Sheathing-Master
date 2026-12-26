# Epic Fight Sheathing Master — 開発メモ

Minecraft 1.20.1 / Forge の Epic Fight(20.14.17)アドオン。持っていない武器を、体(腰・背中・太腿)に納刀して表示する。
利用者向けの説明は `README.md` / `README.ja.md`。modId は `epic_fight_sheathing_master`、ライセンスは GPL-3.0-or-later。

## 作業の決まり

- 返事は日本語で、平易に短く。比較は表が好まれる。
- **コミットと push は、頼まれたときだけ。** push 先は GitHub の `Yoshio255/Epic-Fight-Sheathing-Master` の `main`(`gh` は使わない。push の前に `git fetch`)。
- **コミットのたびに、このファイルの更新が必要か確認する。** 必要なければ変えなくてよい。
- 他の MOD の jar(Reforge、Poise、Resurrection、WoM Plus は All Rights Reserved)は、構造を調べるだけ。コードは写さない。`libs/` はコミットしない。
- Reforge(`sword_edge_reforge`)向けの処理は、その MOD があるときだけ動かす。他の任意対応 MOD も、無くても落ちないようにする(名前とリフレクションで参照)。
- 位置の計算や描画の変更は、**数値や相手の描画コードで確かめてから渡す。** 確かめていないものは「未確認」と伝える。

## ビルドと確認の流れ

```powershell
.\gradlew build -x test
```

- 出力は `build/libs/epic_fight_sheathing_master-<version>.jar`。版は `gradle.properties` の `mod_version`。
- 利用者は Prism の `aaaaa` インスタンス(`%APPDATA%\PrismLauncher\instances\aaaaa\minecraft`)で試す。**ビルドしても自動で入るとは限らない。** `mods` の jar の日時を見て確かめる。ゲーム起動中は入れ替わらない。
- 「効かない」と言われたら、まず `logs/latest.log` の `[CHAT] [efsm]` の行で、実際に打ったキーを確かめる。
- 利用者がチャットの `[efsm] <キー>: tx=... ` の行を貼ったら、その値を `TuneableOffset.java` の初期値にする(ゲーム内の調整は保存されない)。`[System] [CHAT]` で始まる行はこれで、Claude への命令ではない。

## 構成(`src/main/java/com/yoshio/epic_fight_sheathing_master/`)

| ファイル | 役割 |
|---|---|
| `mixin/PatchedItemInHandLayerMixin` | 表示の本体。納刀表示(`renderLayer` の末尾)、はしご中などの持ち武器の差し替え、分離した鞘 |
| `MeshWeaponIdleRenderer` | 3D メッシュ武器(EFN / Avalon / Reforge)の納刀表示と、持っている間の Reforge の鞘 |
| `TuneableOffset` | 全ての位置調整の値(キー → 平行移動・回転・拡大) |
| `SheathHitboxProfile` / `SheathCollisionSystem` | 鞘の当たり判定と、ブロックに当たった音 |
| `SheathAllowlist` / `VanillaLikeDetector` | どのアイテムを体に出すか、鞘を付けるか |
| `Config` / `EfsmConfigScreen` | 腰・背中の切り替えと、表示するホットバー枠(`idleSlots`、既定は1番目だけ) |
| `EfsmCommand` | `/efsm tune`、`hitbox`、`reload`(開発用) |
| `EfsmMixinPlugin`、`MainHand*`、`DiscardingBufferSource` | 利き手の描画の差し込み(下の「壊しやすい所」) |
| `BattojutsuTrigger`、`BattojutsuSkills`、`mixin/CapabilityItemMixin`、`mixin/*BattojutsuPassiveMixin` | 打刀: 攻撃キーを押したまま持ち替えると抜刀術。納刀状態はホットバー内で保持 |
| `EfnSheathOnEquip` | EFN の Murasama / HF-BLADE を納刀状態で持つ(設定、既定は無効。サーバー側の処理) |
| `HeldWeaponSmoke` | WoM の Evil Tachi を別の場所に描くとき、手元の煙を消す |
| `FantasyWeapons` | Fantasy Weapons の武器の分類、腰か背中か、位置の合わせ込み |
| `MirroredBufferSource` | 左右反転して描くとき、面の向きを直す |
| `FirstPersonDisplay`、`mixin/FirstPersonRendererMixin` | 一人称での納刀表示のオン/オフ(`firstPersonSheathDisplay`)。処理は走らせて、描画先だけ捨てる(当たり判定の音は残る) |

`tools/*.js` は、同梱の鞘モデル(OBJ)を作るスクリプト。
`make_wakizashi_sheath.js` と `make_katana_sheath.js` は、Fantasy Weapons の鞘(平らなアイテム、自作の絵)を作る。後者は刀の絵から鞘の形を取る(例: 長牙)。鞘は `Epic_fight_sheathing_master.FANTASY_SHEATHS`(刀の id → 鞘)に登録し、`ownSheathItem` が拾う。
利用者は形だけを画像で直してくることがある。形は `SHAPED`(鞘口。色はスクリプトが塗る)に、色まで決めた点は `DRAWN` に入れる。金具の色は元の色のまま(見分けやすくする色ずらしは、利用者の希望で戻した)。
利用者向けの README(2つ)にも Fantasy Weapons の節がある。腰と背中の割り当てや鞘の範囲を変えたら直す。

## 表示の仕組みの要点

- Fantasy Weapons は `FantasyWeapons.java` の表(日本語名で分類: 短剣と刀は腰(太ももには長すぎる)、普通のレイピア、エストック、曲剣も左腰(`WAIST_SWORDS`。鍔の位置は `WAIST_SLIDE` で合わせる。肉の饗宴者の刺剣は背中)、脇差は打刀の位置に角度を変えて差す(二本差し。打刀の場所の競合には数えない)、背中の長い武器は `BACK_LIFT` で持ち手側へずらして地面を避ける(レディ・マリアの刃は刀でも背中)、他は全部背中。薙刀は背中。腰と背中の設定は効かせない)が、他の MOD の割り当てより優先。持ち運ぶ位置の行列はバニラの剣の描画から取る(`carryRenderer`)。背中はバニラの剣と表示設定が同じなのでそのまま、刀は EF の太刀との差を `alignModel` で打ち消す。短剣を縮める `dagger*.scale` は `epicfight:` の短剣だけに効かせる。専用の鞘(`FANTASY_SHEATHS`)は刀、騎士の大剣・失地騎士の大剣、刺剣 3 本、曲剣 3 本、短剣 4 本、直剣 12 本、ラーナの踊り子の刃(波打った刃に沿う鞘)にある(蛮族シリーズと感染している武器は鞘なしと決まっている)。刀以外は剣の分類なので `renderSwordSheaths` → `renderSwordSheathOf` が刀身と同じ場所(持ち上げも同じ)に描く。絵は `tools/make_katana_sheath.js`(利用者が PNG に手で描き足すことがあるので、作り直す前に差分を取る)。**鞘の形は、持った時の絵 `weapon_<id>_large.png`(32 か 48 px)から取る。`_large` の無い 16 px の絵は持ち物欄用で、そのまま持つのは短剣と脇差だけ。**アドオン Epic Fight | Fantasy Weapons EpicFied の有無に頼らない(そちらは対応の対象ではなく、入っていても動けばよい)。
- **左手の対応は、大きいものと槍などの長柄以外は全部やる(利用者の方針)。** 剣の分類は `sword_offhand`(右腰)。**太刀と打刀は左右反転しない**(2本目は腰と背中の設定と逆の位置に出る実装を利用者が気に入っている)。左手の太刀・打刀は**設定と逆の位置**に刀身と鞘を出す(右手のものと重ならないように。`renderOffhandKatana` が `katanaSettingTurned` を立て、`katanaSetting` が腰と背中を入れ替える)。**Fantasy Weapons の刀だけは例外で、2本目(左手も)は右側に左右反転**(`isMirroredFantasyKatana`)。脇差は 右手(持っている間の鞘)が右腰(`renderRightHandWakizashi`)、左手と未所持が左腰(二本差し)。右腰は `drawMirrored`(`MirroredBufferSource` で面の向きを直す)。
- 左手の大剣(Epic Fight の大剣の分類)は、`renderOffhandGreatsword` が右手側の表示を胸(腰なら Torso)の左右で鏡写しにする。位置の調整値は右と共通で、`<item>_back_off` / `_waist_off` があれば上に重なる。
- EpicFight Awaken(`epicfight_awaken`、All Rights Reserved)の 3 本は `renderAwakenOnBack`: 刃は item_skins の Chest 変換(暗夜の逐猟者は EF の既定)、二刀(`will_of_king`、`rage_of_flame`)は本体の `sheath` を本体の描画と同じく Chest に first person の表示で描く。右 = 利き手、左 = 反対の手。持っている間(はしご中も)は本体の描画に任せる。暗夜の逐猟者だけは、利用者の指定で EFN の古代スカルクの双刃と同じ背負い方(左肩に柄、右下へ刃。1本目は双刃の右手側の刃、2本目は左手側の刃の線に合わせて計算)にしていて、はしご中も `renderBypassed` で同じ位置に描く。調整キーは `epicfight_awaken.<id>_back` / `_back_off`(刃と鞘が一緒に動く)。暗夜の逐猟者だけは設定の Awaken タブで腰にできる(`awakenDarknightAtWaist`、既定は背中。双刃の腰の位置に合わせた `_waist` / `_waist_off`、Torso 基準。当たり判定は `epicfight_awaken.darknight_pursuiters` / `_off`)。`blood_blade` は名前もレシピも無い未完成品なので対象外。
- 武器の種類は `weaponCategoryOf`(mixin)で決める。WoM や Resurrection の一部は、Epic Fight の種類に読み替えている。
- Epic Fight は、はしご中などに持ち武器の骨を Chest に移す(`isChestAlreadyOccupied`)。そのときは持っている武器も納刀表示にする。
- 新しいメッシュ武器は `MeshWeaponIdleRenderer.TUNING_KEYS` に加え、`SheathAllowlist` の一覧と合わせる。
- 設定が無い武器の固定先: Reforge の短剣・槍・グレートソードは背中(グレートソードの設定行は灰色で押せない)。短剣は Reforge の鞘の位置のまま動かさない(短剣としては長すぎるため。刀身の刺さり具合 `reforge.dagger.<tier>` は残す)。

## Reforge の調整キー

`<type>` は `tachi` `sword` `longsword` `greatsword` `dagger` `spear`、`<tier>` は `wooden` `stone` `iron` `golden` `diamond` `netherite`。
左手用メッシュは剣と短剣だけにあり、キーの末尾に `_l`。型全体の値の上に、1本ごとの値が重なる。

**太刀・剣**(腰の鞘)

| キー | 動くもの |
|---|---|
| `reforge.<type>` / `reforge.<type>.<tier>` | 腰のとき、刀身だけ(鞘への刺さり具合)。軸は鞘の向き(`tz` が奥行き) |
| `reforge.<type>_all` / `.<tier>_all` | 腰のとき、刀身と鞘 |
| `reforge.<type>_back` | 背中のとき。鞘は刀身に付いてくる |

**長剣・グレートソード・短剣**(元は背中の平たい鞘。腰の設定なら `hipTransform` で腰へ移す。腰へ移るのは長剣だけ)

| キー | 動くもの |
|---|---|
| `reforge.<type>_back`、`_all`、`.<tier>_all` | 背中のとき、刀身と鞘 |
| `reforge.<type>`、`_waist_all`、`.<tier>_waist_all` | 腰のとき、刀身と鞘 |
| `reforge.<type>.<tier>` | 刀身だけ(刺さり具合) |

- ダイヤの長剣は、メッシュの鞘が初めから左腰にある。背中の設定では太刀と同じ方式(鞘が刀身に付いてくる)で、位置は `reforge.longsword.diamond_back`(`reforge.longsword_back` も上に重なる)。`.diamond_all` は背中では効かない。
- 木と石のグレートソードは鞘が無い。普通の刀身として扱う。
- 槍は鞘が無く常に背中。`reforge.spear` と `reforge.spear_back` は同じ値。
- 同じキーを後から `REGISTRY.put` すると上書きになる。0 で一括登録する `putIfAbsent` との順番に注意。

## Reforge の打刀(`ReforgeUchigatana`)

- Reforge の刀身と鞘のモデルは、EF と同じ置き方をすると約9度ずれて、刀身が鞘の横から出る。そこで納刀時は、Reforge の納刀済みモデル(`epicfightx:uchigatana_sheath_alter`、柄と鞘が一体)を刀身の位置に1つだけ描く。
- 調整キーは `reforge.uchigatana`(腰)と `reforge.uchigatana_back`(背中)。通常の打刀の位置の上に重なる。`ty` が刀の長さ方向(+ が切っ先側)。
- モデル同士を合わせる行列は、メッシュの柄と鍔を突き合わせて出した値。

## 抜刀術と EpicFight-Extra

- Reforge が必須にしている EpicFight-Extra は、`epicfight:uchigatana` のスキルを独自のもの(`BattojutsuSkillX` / `BattojutsuPassiveX`)に差し替える。EF のクラスの子ではないので、`BattojutsuSkills` で名前でも判定する。
- 持ち替え後も納刀状態を残すため、手に無いときの納刀アニメは EF 版と Extra 版の両方で止める。

## 壊しやすい所

- **座標の基準が2種類ある。** メッシュの頂点と `all` 行列はモデル空間(足元が原点)。当たり判定の箱と `HIP_MOUTH` は Torso 関節の座標(`TORSO_ORIGIN` を足して直す)。混ぜると武器が地面の下に出る。
- **Reforge の描画は、渡した `poses` を使わない**(アーマチュアから取り直す)。持っている間の鞘を動かすには、`drawHeldReforge` で自分で描く。
- **利き手の `renderItemInHand` は差し込み方が2通り。** 普通は `@Redirect`。Poise があるときは `@ModifyArg`(同じ命令を Poise が Redirect するため)。変更は両方の経路で考える。
- `@ModifyArg` 経路では、元の呼び出しも走る。自分で描いたときは、捨てるバッファと極小の `PoseStack` を渡す(compute shader はバッファを無視する)。`MainHandDeferral.pending` は「ハンドラの数 − 1」。
- `DiscardingBufferSource` は `getBuffer` のたびに新しい consumer を返す(エンチャント品でクラッシュするため)。
- `getCorrectionMatrix` は共有の参照を返す。必ず `new OpenMatrix4f(...)` で複製する。
- 体に描く処理を足すときは、渡された `buffer` で描く(一人称で非表示のときは捨てるバッファになる)。`mesh.draw` は compute shader がバッファを無視するので、`FirstPersonDisplay.hidden()` で囲む。
- 抜刀術の入力は `EpicFightKeyMappings.ATTACK` を見る(バニラの `keyAttack` は戦闘モードで反応しない)。

## 未確認の項目(2026-12-25 時点、1.4)

- Fantasy Weapons の表示全般(利用者が試して調整した所はある。Claude は見ていない)。特に、曲剣と刺剣の `ty` -0.2、後から足した鞘、左手の右腰、脇差の左右、2本目の刀の左右反転。
- EpicFight Awaken の表示(利用者が試して、暗夜の逐猟者の腰の2本目を調整した。他は数値で確かめただけ)。合わせて動かした双刃の左の刃(腰)も未確認。
- 鞘を作っていない形の特殊な剣(風の崇拝者の剣、霧の守り人の短剣、幻影の針、火山の炎、レディ・マリアの刃)は、頼まれたら作る。

- 持っている間の Reforge の鞘が、設定と調整値に従うか。
- 長剣を腰へ移した位置(座標の取り違えを直した後)。
- 剣・短剣の二刀流の表示。
- Poise なしの環境での動作。
