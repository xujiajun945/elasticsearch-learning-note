# 附录：实战衍生的工程问答集（主线外精选）

> 本篇专门收录在 ES 9.5.7 生产实战过程中顺带延伸出来的**跨技术栈实用问答**（Linux / macOS 运维、Valkey / Redis、Jackson 3、MyBatis、性能工程直觉），与 ES 主线解耦，方便日常速查。

---

## 一、Linux / macOS 系统运维

### Q1：macOS 修改 `/etc/hosts` 后如何立即生效？
保存后一般即时生效，为防 DNS 缓存残留执行一条命令刷新即可：
```bash
sudo dscacheutil -flushcache; sudo killall -HUP mDNSResponder
ping -c 1 anolis8   # 验证解析结果
```

### Q2：Anolis 8（RHEL 8 系）的 `/tmp` 目录会自动清理吗？什么时候清？
**会自动清理**，取决于挂载方式和定时规则：
1. **定时清理（`systemd-tmpfiles`）**：规则在 `/usr/lib/tmpfiles.d/tmp.conf`，默认 **`/tmp` 超过 10 天未被访问/修改的文件自动删除**（`/var/tmp` 为 30 天），由 `systemd-tmpfiles-clean.timer` 每天触发。
2. **重启清空**：若 `df -h /tmp` 显示为内存文件系统 `tmpfs`，每次重启都会瞬间清空；若是普通磁盘（`xfs`/`ext4`）则重启保留、仅按 10 天规则清理。
- **运维规范**：CA 私钥等需长期保存的文件**绝不要留在 `/tmp`**（权限 `1777`），应移至 `/root/` 等受限目录；用完的临时证书包及时手动 `rm -rf`。

---

## 二、Valkey / Redis 实战细节

### Q3：`valkey-cli` 查出来的中文变成 `\xe8\x80\xb3` 乱码了吗？`--raw` 是什么？
- **没乱码！** `\xe8\x80\xb3` 是标准 UTF-8 字节的十六进制转义显示（`耳机` 的 UTF-8 编码）。
- **`--raw`（原始输出模式）**：关闭 `valkey-cli` 默认的引号包裹与非 ASCII 字符转义，按原始字节直接输出给终端，即可正常显示中文与干净 JSON：
  ```bash
  valkey-cli --raw -a <your-password>
  ```

### Q4：`GET` 和 `MGET` 遇到不存在或已失效的 Key 返回什么？
- **`GET`**：直接返回 `null`。
- **`MGET`（例如查 5 个 Key，其中 3 个失效）**：返回的 `List` **严格保持与入参相同的长度（5）和顺序**，失效/不存在的位置用 **`null` 占位**（如 `[val1, null, val3, null, null]`），绝不会自动过滤缩短。
- **Java 避坑**：必须按下标 `for (int i = 0; i < keys.size(); i++)` 对齐取值并判空；严禁直接用 `Collectors.toMap` 塞 `null` value（会抛 NPE）。

### Q5：Jackson 反序列化报 `no String-argument constructor/factory method to deserialize from String value`？
含义：Jackson 期待一个 JSON 对象 `{...}`，实际收到了一个 JSON 字符串 `"..."`。常见 2 大原因：
1. **Valkey 双重序列化**：先手动 `JsonUtils.toJson(obj)` 转成 `String`，又塞进了配了 JSON 序列化器的 `ValkeyTemplate<String, Object>`，导致存进去变成带反斜杠转义的字符串 `"{\"id\":1001}"`。**解法**：统一用 `StringValkeyTemplate` 手动序列化/反序列化，或存对象时不要提前 `toJson`。
2. **命中防穿透空占位字符串（如 `"NULL"`）**：忘记先 `if ("NULL".equals(raw)) return null;` 就直接丢给反序列化。

---

## 三、Spring Boot / Jackson 3 / MyBatis 细节

### Q6：Valkey 和 Java 业务（Web HTTP 接口）能共用同一个 `JsonMapper` 吗？
- **用 `StringValkeyTemplate` + `JsonUtils`**：**完全可以共用**标准驼峰 `JsonMapper`（显式传 `Product.class`，无 `@class` 污染）。
- **绝对不能共用的 2 个场景**：
  1. **ES 客户端的 `Jackson3JsonpMapper`**：配了 `SNAKE_CASE` 下划线策略，必须独立构建；
  2. **开启了 `activateDefaultTyping`（写 `@class`）的 `ValkeyTemplate<String, Object>`**：必须通过 `rebuild()` 派生独立副本，避免污染 Web HTTP 响应。

### Q7：ES 日期格式 `strict_date_optional_time` 是什么意思？
ES 内置默认 ISO-8601 日期格式：
- `strict`：严格补零（`2026-01-05`，不能写 `2026-1-5`）；
- `date`：`yyyy-MM-dd` 必填；
- `optional_time`：`T` 开头的时间、毫秒和时区可选（如 `2026-12-19T10:30:00.123+08:00`）。
- 兼容 MySQL 空格时间格式时，用 `||` 拼接：`"yyyy-MM-dd HH:mm:ss.SSS||yyyy-MM-dd HH:mm:ss||strict_date_optional_time||epoch_millis"`。

### Q8：MyBatis XML 里写 `<=` 为什么报错？
`<` 是 XML 标签起始符，在 MyBatis Mapper XML 中必须写成 **`&lt;=`**（或用 `<![CDATA[ ... ]]>` 包裹条件块）。

---

## 四、后端性能工程直觉

### Q9：业务代码里写普通内存 `for` 循环会影响接口 RT 吗？
**几乎不占 RT！** 牢记内存与网络 IO 的数量级差距：
- **纯内存 `for` 循环（1,000 条对象拼装 + `HashMap.get`）**：**`0.01ms ~ 0.05ms`（微秒级）**；
- **1 次 Valkey / Redis 网络 IO**：**`0.5ms ~ 2ms`**（高 2 个数量级）；
- **1 次 MySQL / ES / RPC 网络 IO**：**`2ms ~ 30ms+`**（高 3~4 个数量级）。

**优化铁律**：宁可在内存里多遍历几遍收集 ID、合并成 **1 次批量 `IN` / `MGET` / `_mget`**，也绝不在 `for` 循环里发 N 次网络 IO！
- **仅需避开 2 个纯内存陷阱**：① 隐式 `O(N²)` 嵌套（如循环里调 `list.contains()`，应先转 `HashSet`/`HashMap`）；② 循环内反复编译正则或高频创建大对象触发 GC。
