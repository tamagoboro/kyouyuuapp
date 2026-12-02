# おうち伝言板（kyouyuuapp）

家族で「今から帰る」「ご飯いらない」「牛乳買ってきて」をワンタップで送り合うAndroidアプリ。

- 伝言・定型ボタン・👍了解・更新ボタン・ウィジェット・通知
- データはSupabase（Drawkerと同じプロジェクト、`kazoku_` で始まるテーブル）
- 最初に `supabase/schema.sql`、つづけて `supabase/v2.sql` をSupabaseのSQL Editorで1回ずつ実行する
- `main` にpushするとGitHub ActionsがビルドしてReleases「latest」に `kyouyuuapp.apk` を置く
