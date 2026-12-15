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

`tools/*.js` は、同梱の鞘モデル(OBJ)を作るスクリプト。

## 表示の仕組みの要点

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
- 抜刀術の入力は `EpicFightKeyMappings.ATTACK` を見る(バニラの `keyAttack` は戦闘モードで反応しない)。

## 未確認の項目(2026-12-11 時点、1.3.1 の開発中)

- 持っている間の Reforge の鞘が、設定と調整値に従うか。
- 長剣を腰へ移した位置(座標の取り違えを直した後)。
- 剣・短剣の二刀流の表示。
- Poise なしの環境での動作。
