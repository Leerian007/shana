# 个人助手重构基线（第一阶段 Step 1）

基线提交为 0702daf。使用 JDK 21 和 Maven 3.9.10，在独立目录运行 mvn clean test。QQ 自动连接在基线测试中关闭。

11 个 Maven 子模块构建成功。共 286 项测试，285 项通过，1 项真实模型测试跳过。已恢复 SHANA_RUN_LIVE_TEST 显式启用条件。

已检查 Flyway V1–V5 迁移脚本。Spring Boot 装配测试使用测试配置，实际数据库迁移仍待联调。

## 配置检查

对本地 Git 历史做了常见凭证模式扫描，发现 QQ 令牌存在非空默认值。已移除该值，旧提交仍保留原值。部署者需在 NapCat 轮换有效令牌并更新 SHANA_QQ_ACCESS_TOKEN。未改写历史。扫描不保证发现所有凭证。

本机 application-secret.yml 已被 Git 忽略，但构建时可能被复制到 target/classes。发布构建应隔离本地密钥。仓库没有可审查的运行日志文件，测试日志未发现上述令牌。
