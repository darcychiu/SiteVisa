# 筑迹（BuiltTrace / 原 SiteVisa）

面向公路工程外业养护与施工现场的 **Android 采集 App + 云端实时协作服务端 + 电脑网页端**。支持离线采集、联网自动增量上传、多人实时同步、GPS 平曲线反算桩号及一键汇总导出标准 Word 签证单。

---

## 核心功能

### 1. 手机端外业采集（Android）
- **精简高效的工作台层级（v2.1）**：
  - 打开 App 自动直达当前**项目工作台**（`现场签证` | `工序留痕` | `今日/最近` 三大平级 Tab，顶栏一键切换项目）。
  - 现场签证：`签证大类 → 段落/部位 → 记录列表（顶部病害芯片筛选 + 录入页直接切换病害，顺桩连续采集）`。
  - 工序留痕：`项目工作台「工序留痕」Tab → 工序记录（支持单点或起止桩号）`。
- **全局可修改模板库 + 新建项目按需选取**：预置 4 大类签证、27 种病害及处置工艺、20 项养护大修工序（沥青相关排前）作为全局可修改模板库；新建项目后手动勾选本项目涉及的病害与工序，项目内仅展示所选类型，清爽不杂乱。
- **桩号自动格式化**：输入米数（如 `14052.089`）实时转换为 `K14+052.089`，超出当前段落范围自动提醒。
- **GPS 结合平曲线算桩号**：内置 S36 平曲线（线元法）与上海 2000 坐标反算，支持一键读取当前桩号、左右偏距并自动判断上/下行；提供独立「GPS 桩位测量与校准」页面，支持单次测桩与现场单点校准。
- **多阶段照片管理**：默认包含「铣刨前」「铣刨后」「处置」「举牌确认」「其他」，支持自定义与排序、重命名；照片按长边 2048px 高清压缩保存，可随时查看或修改照片分类。
- **一键导出 Word**：支持单病害导出及段落内勾选多病害汇总导出，自动生成封面基本信息表、工程量汇总表、三栏照片明细表及三方签认栏，支持直接分享至微信/QQ。
- **应用内自动更新**：支持启动静默检查及手动检查 GitHub Releases，应用内下载进度展示与一键覆盖安装（保留全部本地数据）。

### 2. 2.0 联网多人实时协作 & 电脑网页端
- **离线优先（Offline-First）**：高速盲区无网时正常录入、拍照；恢复网络后自动增量上传，后台队列上传照片。
- **实时同步（WebSocket）**：队友录入记录或补拍照片后，其他成员手机与电脑网页端秒级自动刷新；列表仅拉取轻量缩略图，查看大图或生成 Word 时按需拉取 2048px 高清图。
- **身份与权限控制**：
  - 使用 **姓名 + 口令** 登录团队，支持区分 **普通成员** 与 **管理员**。
  - 每条记录保留创建人、最后修改人及时间戳；删除项目/段落/记录/照片仅限管理员或创建人操作，防止误删队友数据。
- **配套电脑网页端**：浏览器访问服务端地址即可查看全队实时数据、录入/编辑记录、上传照片及勾选多病害一键导出 Word。
- **老版本数据平滑上云**：从 1.x 升级到 2.0 并登录团队后，可一键将手机本地已有数据全部上传到云端。

---

## 仓库结构

```text
SiteVisa/
├── app/                     # Android 客户端源码（Kotlin + Jetpack Compose）
├── keystore/                # 固定签名证书（用于覆盖安装保留本地数据）
├── server/                  # 2.0 服务端与电脑网页端（FastAPI + SQLite + WebSocket）
│   ├── app.py               # API、增量同步、WebSocket 推送、照片压缩
│   ├── docx_export.py       # 电脑端 Word 导出引擎（python-docx）
│   ├── static/index.html    # 配套电脑网页端单页应用
│   ├── requirements.txt     # Python 依赖
│   └── .env.example         # 服务端环境变量模板
├── CHANGELOG.md             # 版本更新记录
└── README.md
```

---

## 服务端部署指引（自托管）

> 服务端要求 Python 3.10+，建议使用独立 HTTPS 端口（如 `8443`）配合现有域名证书运行。

1. 将 `server/` 目录上传至服务器（如 `/opt/sitevisa`）：
   ```bash
   python3 -m venv /opt/sitevisa/.venv
   /opt/sitevisa/.venv/bin/pip install -r /opt/sitevisa/requirements.txt
   ```
2. 复制 `.env.example` 为 `.env` 并修改口令、随机密钥及证书路径（权限设为 `600`）：
   ```ini
   SITEVISA_PORT=8443
   SITEVISA_MEMBER_PASSCODE=<团队成员口令>
   SITEVISA_ADMIN_PASSCODE=<管理员口令>
   SITEVISA_ADMIN_NAME=<管理员姓名>
   SITEVISA_TOKEN_SECRET=<随机长字符串>
   SITEVISA_DATA_DIR=/opt/sitevisa/data
   SITEVISA_SSL_CERT=/path/to/fullchain.cer
   SITEVISA_SSL_KEY=/path/to/private.key
   ```
3. 使用 `uvicorn` 启动服务（推荐配置 systemd 守护进程）：
   ```bash
   /opt/sitevisa/.venv/bin/uvicorn app:app \
     --host 0.0.0.0 --port ${SITEVISA_PORT} \
     --ssl-certfile ${SITEVISA_SSL_CERT} --ssl-keyfile ${SITEVISA_SSL_KEY}
   ```
4. 手机 App 在首页点 **「登录」** 填入服务器地址（`https://your-domain:8443`）、姓名和口令即可接入团队；电脑浏览器直接打开同一地址即可进入电脑协作端。

---

## 客户端编译

推送到 `main` 分支后由 GitHub Actions 自动编译 Release APK 并发布至仓库 Releases 页面；新版本与旧版本使用同一固定签名证书，可直接覆盖安装。
