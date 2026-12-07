# 小石子食堂点评

本项目由独立安卓客户端 `xiaoshizi-app` 和独立后端 `xiaoshizi-backend` 组成。客户端复用小石子的点评界面、社区账号界面和领域模型，拥有独立的应用 ID，并直接访问食堂 API。`backend/` 是 UPC Pocket 的校园账号托管工程，由它自己的进程、数据库和密钥管理。

## 开发计划

1. **窗口点评闭环**。按校区、餐厅、楼层浏览窗口。匿名可浏览目录和评价，登录可提交 1–5 星、文字、推荐菜名和标签。每人每窗口一条评价，可删除本人评价后重新评分。服务端计算样本量和平均分，点赞按用户记录。社区注册、登录和学校账号登录最终都签发同一种食堂业务会话。
2. **导入真实目录并试点**。用后勤提供的布局和窗口资料确定稳定 ID、楼层和实际编号，关闭演示目录。根据校方 SSO 注册要求确认回调、票据校验、属性释放和真实本人验收。按试点方式决定是否关闭社区注册。
3. **扩展餐饮功能**。基于试点数据增加评分维度、动态榜单和反馈处理，再按每日菜单、食材、份量、价格和营养数据增加热量估算及带理由的搭配推荐。后续并入 UPC Pocket 时沿用同一服务及数据，由宿主装配入口。

## 本机联调

在仓库根目录，使用 JDK 21 启动后端。默认监听 `127.0.0.1:8081`，H2 文件数据库保留注册账号、会话及点评，数据文件位于服务工作目录下的 `data/`。

```powershell
.\xiaoshizi-backend\gradlew.bat -p xiaoshizi-backend bootRun
```

也可以在后端项目目录内直接运行构建后的 JAR。

```powershell
cd xiaoshizi-backend
java -jar build/libs/xiaoshizi-backend-0.1.0.jar
```

用目录接口检查服务状态：

```powershell
Invoke-RestMethod http://127.0.0.1:8081/api/xiaoshizi/v1/food/catalog
```

用独立客户端进行联调：

```powershell
.\gradlew.bat -p xiaoshizi-app assembleDebug
```

模拟器的默认后端地址为 `http://10.0.2.2:8081`。USB 调试真机可运行 `adb reverse tcp:8081 tcp:8081`，并用 `-PxiaoshiziBackendBaseUrl=http://127.0.0.1:8081` 重新构建 Debug。团队服务器使用 `-PxiaoshiziBackendBaseUrl=https://<服务域名>`。调试 APK 的应用 ID 是 `com.upcpocket.xiaoshizi.debug`，正式应用 ID 是 `com.upcpocket.xiaoshizi`。当前客户端会话存在运行中的进程内，关闭进程后可重新登录，已提交评价从后端读取。

## 接口一览

此前的[小石子后端指引](https://github.com/Infinitemoonx/UPCPocketx/blob/e0c4a35684f035be829832ef14d65882a56e05f8/docs/design/xiaoshizi-backend-guide.md)是设计参考。此处描述独立 App 使用的窗口点评契约。路径统一以 `/api/xiaoshizi/v1` 开头，成功返回 `{ "ok": true, "data": ... }`，失败提供 `error.code` 和 `error.message`。请求鉴权使用 `Authorization: Bearer <accessToken>`。

| 接口 | 用途 |
| --- | --- |
| `POST /auth/register`、`POST /auth/login` | 社区账号注册与登录，输入 `username`、`password`，注册可附 `nickname` |
| `POST /auth/refresh`、`POST /auth/logout` | 刷新会话、退出登录 |
| `GET /users/me`、`PATCH /users/me` | 当前账号及昵称更新 |
| `GET /food/catalog`、`GET /food/stalls` | 浏览或检索窗口。目录响应的 `demo` 表示演示数据 |
| `GET /food/stalls/{stallId}/reviews` | 窗口评价，提供 `cursor`、`limit`、`sort`，独立 App 首版显示最近 50 条 |
| `POST /food/stalls/{stallId}/reviews` | 登录后提交 `rating`、`content`，可附 `recommendedDish`、`tags`，同账号重复评分返回 409 |
| `DELETE /food/reviews/{reviewId}` | 作者删除本人评价 |
| `PUT /food/reviews/{reviewId}/like`、`DELETE /food/reviews/{reviewId}/like` | 设置或取消点赞，重复请求保留相同结果 |

## 两套登录

- 社区账号默认开放注册，密码只保存服务端哈希。以 `XSZ_LOCAL_REGISTRATION=false` 控制注册入口。访问及刷新令牌各自独立，服务端保存令牌摘要。
- 学校账号需校方登记 HTTPS 回调，并确认 CAS 校验地址、服务器网络和可释放的稳定身份字段。学校页面完成密码及额外验证。后端验证一次性服务票据，以保密 HMAC key 派生校园主体引用，再签发食堂业务会话。两套账号分配各自用户 ID，同名不会自动合并。
- 启用 CAS 时设置 Spring 配置 `xiaoshizi.cas.enabled`、`xiaoshizi.cas.login-url`、`xiaoshizi.cas.validator-url`、`xiaoshizi.cas.service-url` 及 `xiaoshizi.cas.subject-key-base64`。对应环境变量是 `XSZ_CAS_ENABLED`、`XSZ_CAS_LOGIN_URL`、`XSZ_CAS_VALIDATOR_URL`、`XSZ_CAS_SERVICE_URL`、`XSZ_CAS_SUBJECT_KEY_BASE64`。回调为 `GET /api/xiaoshizi/v1/auth/cas/callback`，校方服务登记需允许该 HTTPS 回调携带一次性 `state` 参数。服务票据用于服务器校验，安卓端使用 `POST /auth/cas/start` 发起浏览器登录及 `POST /auth/cas/exchange` 兑换应用会话。学校登录默认关闭。部署时保持回调查询参数和请求正文脱离访问日志。当前待认证状态保存在单个进程中，代理需要把一次流程的请求交给同一实例。
- 校内试点使用 HTTPS 网关及独立数据库，可通过 `XSZ_DATABASE_URL`、`XSZ_DATABASE_USER`、`XSZ_DATABASE_PASSWORD` 配置 PostgreSQL。配置密钥从部署环境安全注入。使用真实目录时通过 `XSZ_DEMO_CATALOG=false` 禁用演示种子，并以空的新数据库开始导入，避免把演示数据当作台账。

协议和部署依据见 [Apereo CAS 规范](https://apereo.github.io/cas/development/protocol/CAS-Protocol-Specification.html)、[校方 HTTPS 通知](https://nic.upc.edu.cn/2026/0626/c7405a495987/pagem.htm)和 [UPC Pocket 账号边界](https://github.com/Infinitemoonx/UPCPocketx/blob/e0c4a35684f035be829832ef14d65882a56e05f8/docs/adr/002-account-generation-and-business-sessions.md)。
