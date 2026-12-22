# Sandbox session runtime

此服务实现 SaaSForge `sandbox-function-v1` 数据面。生产只支持 `session-instance`：阿里云函数 Session、腾讯云函数实例或 OpenSandbox 实例本身就是 Worker，实例内不再创建 Docker 容器。

## 部署

Runtime 需要 Python 3.12、Linux、root Supervisor、`setpriv`/`prlimit`、`libseccomp`，以及挂载到所有轮换物理 Session 的共享持久目录。云厂商必须启用实例级 Session affinity；普通无状态调用不能承载持续的进程、PTY、watch 或端口连接。

CPU 需要可验证的 Linux cgroup v2 带宽配额，具体前置条件见下文。没有 CPU controller、配额无限或现有配额大于请求且不能委派时，进程启动返回 `SANDBOX_CPU_LIMIT_UNAVAILABLE`，不会执行用户代码。

从仓库根目录构建镜像：

```sh
docker build -f functions/sandbox-runtime/Dockerfile -t saasforge/sandbox-runtime:session-v1 .
python3 -m pip install './functions/sandbox-runtime[test]'
```

主要配置：

| 环境变量 | 用途 |
| --- | --- |
| `SANDBOX_EXECUTION_BACKEND` | 生产固定为 `session-instance` |
| `SANDBOX_USER_UID` / `SANDBOX_USER_GID` | 每 Sandbox 动态身份池的起始 UID/GID，必须与 root Supervisor 不同 |
| `SANDBOX_SESSION_ROUTING_TYPE` / `SANDBOX_SESSION_ROUTING_KEY_NAME` | 云函数实例亲和的可信来源，分别配置 `HEADER`/`COOKIE` 与固定键名 |
| `SANDBOX_PHYSICAL_SESSION_BINDING` | OpenSandbox 等单实例运行时由控制面注入的实例绑定摘要；云函数不得用调用方可设置的值代替平台实例身份 |
| `SANDBOX_RUNTIME_TOKEN` | 控制 API 和 HTTP/WebSocket proxy 的 Bearer 密钥；缺失即拒绝 |
| `SANDBOX_RUNTIME_DIR` | SQLite、收据、快照、spool 和工作区所在的共享持久挂载；生产必须显式配置且不能位于 `/tmp` |
| `SANDBOX_WORKSPACE_BINDING` | 持久存储身份，必须与 Java Cloud Function Provider 的 `workspace-binding` 完全相同 |
| `SANDBOX_RUNTIME_HOST` | 监听地址，默认 `0.0.0.0` |
| `PORT` / `SANDBOX_RUNTIME_PORT` | 监听端口，默认 `8080` |
| `SANDBOX_RUNTIME_MAX_BODY_BYTES` | 控制 HTTP 请求体上限，默认 2 MiB |
| `SANDBOX_CPU_CGROUP_ROOT` | 可选：宿主预先委派且 root 独占维护的 cgroup v2 子树绝对路径，已启用 `cpu` subtree controller；不能指向普通目录 |
| `SANDBOX_TCP_RELAY_ENDPOINT` | TCP 反向中继的 `tls://host:port` 地址 |
| `SANDBOX_TCP_RELAY_CA_CERT` | 校验中继服务端证书的 CA 文件 |
| `SANDBOX_TCP_RELAY_CLIENT_CERT` / `SANDBOX_TCP_RELAY_CLIENT_KEY` | Session 实例的 mTLS 客户端身份 |
| `SANDBOX_TCP_RELAY_CAPABILITY_KEY_BASE64` | 至少 32 字节的 capability HMAC 密钥（Base64） |

运行容器时保持 root 只读层，精确授予 `CHOWN`、`DAC_OVERRIDE`、`SETPCAP`、`SETUID`、`SETGID`、`KILL`，并把阿里 NAS / 腾讯 CFS 等支持 POSIX 锁的共享持久卷挂载为 Runtime 管理目录；禁止 `--privileged`，也不挂载容器引擎 socket。相同 `workspace-binding` 的所有物理 Session 必须看到同一挂载，另一个 binding 不能复用该目录。`CHOWN`/`DAC_OVERRIDE` 用于给每个逻辑 Sandbox 分配不同的数值 UID/GID，`SETPCAP` 只用于在降权时清空子进程 bounding set。控制数据库、token、快照与 spool 对用户身份不可读，每个 Sandbox 身份只能写入自己的 `0700` 工作区。

本地容器门禁示例（命名 volume 只用于验证共享挂载契约）：

```sh
docker run --rm --read-only --cpus=1 --cap-drop=ALL \
  --cap-add=CHOWN --cap-add=DAC_OVERRIDE --cap-add=SETPCAP \
  --cap-add=SETUID --cap-add=SETGID --cap-add=KILL \
  --security-opt=no-new-privileges:true \
  --mount type=volume,src=saasforge-sandbox-runtime,dst=/runtime \
  -e SANDBOX_RUNTIME_DIR=/runtime \
  -e SANDBOX_WORKSPACE_BINDING=durable-workspace-v1 \
  -e SANDBOX_PHYSICAL_SESSION_BINDING=sha256:09b5f276c9cd0619ddd61bcf4127beb2e5560256a8ce75679affc6f81f2d2296 \
  -e SANDBOX_RUNTIME_TOKEN=CHANGE_ME \
  -p 18080:8080 saasforge/sandbox-runtime:session-v1
```

## 接口与端口数据面

`POST /invoke`、`/managed-function`、`/operations`、`/events` 校验 `Authorization: Bearer …`。`/invoke` 与 `/managed-function` 接受 `input` 为原生 `sandbox-function-v1` envelope 的 Managed Function 包装并返回 `{schemaVersion:"v1",output:...}`；`/operations` 只接受原生 `sandbox-function-v1` envelope，不提供旧命令转换。`GET /healthz` 只做进程存活检查；认证后的 `HEALTH` 检查 Linux、root、用户身份和 launcher 前置条件。

HTTP/HTTPS/WebSocket 租约通过 `/sandbox-ports/{leaseId}/...` 访问，入口同时校验 Runtime token 和 `X-SaaSForge-Sandbox-Fence`，只连接当前实例 loopback，并删除控制凭据与 hop-by-hop Header。TCP 不做被动公网监听：实例使用 mTLS 主动连接中继，首帧只发送最长 30 秒的 HMAC capability，不发送厂商 Session ID。暂停、epoch/route/fence 变化、到期和撤销都会断开旧连接；恢复后仍有效的 TCP 租约会重连。

## 执行与恢复语义

- 每个物理 Session ID 只路由一个 Sandbox；共享持久目录按 Sandbox ID 分区，可同时保存多条逻辑实例。每次调用同时校验 `workspaceBinding + physicalSessionBinding`：固定 Header/Cookie 只负责亲和路由，物理绑定必须来自平台控制的实例身份（阿里 FC 为 `FC_INSTANCE_ID`，并与 Session API 的 `containerId` 对照；OpenSandbox 由控制面注入摘要）。错路由、请求体自报摘要、缺失平台实例身份或错挂载均 fail closed，原始实例 ID 不写入 Runtime 状态。
- 用户进程使用非 root UID、空附加组、`no-new-privileges`、空 capability set、全新环境和 prlimit；不继承阿里、腾讯或 Runtime 控制凭据。可信守卫始终以干净环境和 Python `-I -S` 启动，调用方环境以 JSON 参数传递，仅在 seccomp 安装后的最终 exec 使用。因此用户 `PYTHONPATH`、`sitecustomize`、`LD_PRELOAD` 不会提前影响守卫。`networkAllowed=false` 由 seccomp 拒绝 socket/连接系统调用，`backgroundProcessAllowed=false` 由同进程组子收割器在主命令退出时清理后代；root Supervisor 另外监控降权守卫退出、杀死余留进程组并收割孤儿，即使用户主动杀死自己的守卫也不能留下未授权后台进程。
- `PROCESS_START.limits` 对地址空间、输出、打开文件、进程数和墙钟时间实施真实限制。stdin 单次最多 4096 字节；`PROCESS_WAIT` 单次最多等待 30 秒且等待时释放操作锁。
- `cpuCount` 是 CPU 带宽上界，默认 1，必须为有限正数，布尔值非法；不是累计 CPU 秒数或独占核数。有可信委派目录时，每次命令创建 `cpu.max = floor(cpuCount * 100000) 100000` 的独立子组，root 启动阶段先加入，再降权执行，所有后代继承；支持最小 0.01 核，全部成员退出后删除空组。Supervisor 应位于独立叶子组，委派目录已开启 CPU controller 且无内部进程，目录及到挂载点的父目录须 root 所有且不能被组/其他用户写入。生产无需 `SYS_ADMIN` 或 privileged 容器，委派由宿主准备。
- 未配置委派时，只接受 `/sys/fs/cgroup` 真实 cgroup v2 的只读挂载，并检查当前组和可见祖先的有限 `cpu.max`。有效上界必须不大于请求 `cpuCount`。例如 `--cpus=1` 可承接默认 1 核请求；0.25 核请求需 `--cpus=0.25` 或委派；4 核容器不能无委派承接 1 核请求。此模式所有命令与控制服务共享容器总额，只承诺上限，不承诺独立容量、保留量或最低吞吐；Provider 必须配置真实内核 quota，单纯声明 vCPU 规格或 CPU affinity 不足以通过检查。暂停/退出/后台进程均不移除仍有成员的组限额。
- PTY 使用真实 master/slave，resize 通过 `TIOCSWINSZ`；进程 registry 丢失后返回 `UNKNOWN` 和 attach gap，不伪造可恢复连接。
- `PROCESS_ATTACH` 可传 `cursor="stdoutOffset:stderrOffset"` 和 `maxBytes`（整数 1..65536，默认 65536），返回 `stdoutBase64` / `stderrBase64` 原始字节、`nextCursor`、`eof`、`truncated`、`gap`。两个流共享本次字节预算，正常分页不设置 truncated；只有永久达到总输出限制才设置。EOF 要求进程 EXITED 且 spool reader 已全部落盘结束、两个偏移均到末尾；丢失文件、reader 错误或 UNKNOWN 返回 gap，不能被视作完整 EOF。旧 afterSequence 调用仍返回文本 streams；字节游标调用不重复附送文本 frames。每次轮询使用新的 operationId/idempotencyKey，重放同键会返回原收据。
- 文件读写、列举、移动和删除使用逐段 `openat`/`O_NOFOLLOW` 与目录 FD，不在路径校验后重新按字符串打开；watch 使用 inotify 和有界 sequence，overflow/运行时重启返回 gap。Snapshot 只保存经 manifest/digest 校验的工作区文件，不声称恢复 PID、内存、PTY 或 TCP。
- 控制状态是技术过程数据，以 sandbox、tenant、source App、binding、fence、operation 和时间追踪，不伪造人工主体。SQLite 与文件锁串行化副作用，先落 UNKNOWN 收据；只有持久状态能证明的 create/process start/只读操作和已发布 snapshot replacement 才能恢复，无法证明的写操作保持 UNKNOWN。
- Runtime 不人为限制逻辑 Sandbox 的总寿命。云厂商物理实例达到上限时由控制面轮换：旧实例先 PREPARE 并终止进程/PTY/watch/端口，新实例从相同持久挂载 ACTIVATE；跨物理 Session 只保留工作区，不承诺恢复 PID、内存或连接。

OpenSandbox 适配器会为每个官方 Sandbox 实例注入 `/var/lib/saasforge-sandbox-runtime`、prepared binding digest 和由该实例 runtime bearer token 导出的物理会话摘要；该目录随 OpenSandbox 实例存活，不参与云函数的跨物理 Session 轮换。

## 验证

```sh
cd functions/sandbox-runtime
python3.12 -m pytest -q
```

隔离用例必须在构建后的 Linux 容器中执行；macOS 上相关 case 会明确 skip。真实阿里云、腾讯云和 OpenSandbox 部署仍需在目标账号与网络环境中验收。

独立守卫/CPU 回归：设置 `SANDBOX_AUDIT_IMAGE` 为本次构建的独立镜像标签，运行 `tests/test_runtime_guard_container.py`。普通用例使用断网容器；委派用例仅对一次性容器的私有 cgroup namespace 授予 `SYS_ADMIN` 来准备委派测试环境，不是生产部署配置。
