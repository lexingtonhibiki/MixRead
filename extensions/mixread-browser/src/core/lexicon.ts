import type { FsrsCardState, LexicalTier, PackId, WordEntry, WordSortKey } from './types.ts';
import { dormancyDaysRemaining, isCardDueForExposure } from './fsrs5.ts';

export interface PackMetadata {
  readonly id: PackId;
  readonly name: string;
  readonly shortName: string;
  readonly description: string;
}

export const PACK_METADATA: readonly PackMetadata[] = [
  {
    id: 'core-zh-en',
    name: '核心通用 · Core',
    shortName: '核心通用',
    description: '高频日常叙事与现代阅读核心词汇',
  },
  {
    id: 'domain-tech',
    name: '程序员 · 技术文档',
    shortName: '技术文档',
    description: '系统设计、分布式、API 与工程排障高频术语',
  },
  {
    id: 'domain-ecommerce',
    name: '跨境电商 · 选品运营',
    shortName: '跨境电商',
    description: '产品卖点、履约物流、转化与风控运营词汇',
  },
  {
    id: 'domain-academic',
    name: '留学 · 学术写作',
    shortName: '学术写作',
    description: '论文论证、实证分析、综述与批判写作高频词',
  },
];

type CompactRow = readonly [
  id: string,
  source: string,
  target: string,
  ipa: string,
  pos: string,
  zhMeaning: string,
  tier: LexicalTier,
  aliases?: readonly string[],
];

function hydratePack(packId: PackId, rows: readonly CompactRow[]): readonly WordEntry[] {
  return rows.map(([id, source, target, ipa, pos, zhMeaning, tier, aliases]) => ({
    id,
    packId,
    source,
    sourceAliases: aliases,
    target,
    ipa,
    pos,
    zhMeaning,
    tier,
  }));
}

const CORE_ROWS: readonly CompactRow[] = [
  ['core:hesitate', '犹豫', 'hesitate', '/ˈhɛzɪteɪt/', 'v.', '犹豫', 2],
  ['core:glimpse', '一瞥', 'glimpse', '/ɡlɪmps/', 'n.', '一瞥', 3, ['瞥见']],
  ['core:whisper', '低语', 'whisper', '/ˈwɪspər/', 'v.', '低语', 2, ['轻声说']],
  ['core:silence', '沉默', 'silence', '/ˈsaɪləns/', 'n.', '沉默', 1, ['寂静']],
  ['core:relief', '宽慰', 'relief', '/rɪˈliːf/', 'n.', '松一口气', 2, ['解脱']],
  ['core:anxious', '焦虑', 'anxious', '/ˈæŋkʃəs/', 'adj.', '焦虑的', 2],
  ['core:stubborn', '固执', 'stubborn', '/ˈstʌbərn/', 'adj.', '固执的', 3, ['倔强']],
  ['core:subtle', '微妙', 'subtle', '/ˈsʌtəl/', 'adj.', '微妙的', 3, ['细微']],
  ['core:fragile', '脆弱', 'fragile', '/ˈfrædʒəl/', 'adj.', '脆弱的', 3],
  ['core:resilient', '韧性', 'resilient', '/rɪˈzɪliənt/', 'adj.', '有韧性的', 4],
  ['core:vivid', '生动', 'vivid', '/ˈvɪvɪd/', 'adj.', '生动的', 3, ['鲜明']],
  ['core:obscure', '晦涩', 'obscure', '/əbˈskjʊr/', 'adj.', '晦涩的', 4, ['模糊']],
  ['core:inevitable', '必然', 'inevitable', '/ɪnˈɛvɪtəbəl/', 'adj.', '不可避免的', 3, ['必然的']],
  ['core:reluctant', '勉强', 'reluctant', '/rɪˈlʌktənt/', 'adj.', '不情愿的', 3, ['不情愿']],
  ['core:genuine', '真诚', 'genuine', '/ˈdʒɛnjuɪn/', 'adj.', '真诚的', 2, ['真正的']],
  ['core:chaos', '混乱', 'chaos', '/ˈkeɪɑːs/', 'n.', '混乱', 2],
  ['core:momentum', '势头', 'momentum', '/moʊˈmɛntəm/', 'n.', '势头；动量', 4],
  ['core:threshold', '门槛', 'threshold', '/ˈθrɛʃhoʊld/', 'n.', '门槛；阈值', 4, ['阈值']],
  ['core:dilemma', '困境', 'dilemma', '/dɪˈlɛmə/', 'n.', '两难困境', 3, ['两难']],
  ['core:consensus', '共识', 'consensus', '/kənˈsɛnsəs/', 'n.', '共识', 4],
  ['core:incentive', '激励', 'incentive', '/ɪnˈsɛntɪv/', 'n.', '激励；动机', 4],
  ['core:leverage', '杠杆', 'leverage', '/ˈlɛvərɪdʒ/', 'v.', '利用；杠杆', 4, ['撬动']],
  ['core:insight', '洞察', 'insight', '/ˈɪnsaɪt/', 'n.', '洞察力', 3],
  ['core:perspective', '视角', 'perspective', '/pərˈspɛktɪv/', 'n.', '视角', 3, ['观点']],
  ['core:trajectory', '轨迹', 'trajectory', '/trəˈdʒɛktəri/', 'n.', '轨迹', 4],
  ['core:priority', '优先级', 'priority', '/praɪˈɔːrəti/', 'n.', '优先事项', 2, ['优先']],
  ['core:constraint', '约束', 'constraint', '/kənˈstreɪnt/', 'n.', '约束；限制', 4, ['限制']],
  ['core:trade-off', '权衡', 'trade-off', '/ˈtreɪdˌɔːf/', 'n.', '权衡取舍', 3],
  ['core:catalyst', '催化剂', 'catalyst', '/ˈkætəlɪst/', 'n.', '催化剂', 4],
  ['core:artifact', '产物', 'artifact', '/ˈɑːrtɪfækt/', 'n.', '制品；产物', 4],
  ['core:narrative', '叙事', 'narrative', '/ˈnærətɪv/', 'n.', '叙事；故事', 3],
  ['core:nostalgia', '怀旧', 'nostalgia', '/nɑːˈstældʒə/', 'n.', '怀旧', 4],
  ['core:serene', '宁静', 'serene', '/səˈriːn/', 'adj.', '宁静的', 4],
  ['core:solitude', '独处', 'solitude', '/ˈsɑːlɪtuːd/', 'n.', '独处', 4],
  ['core:ambition', '野心', 'ambition', '/æmˈbɪʃən/', 'n.', '抱负；野心', 2, ['抱负']],
  ['core:curiosity', '好奇心', 'curiosity', '/ˌkjʊriˈɑːsəti/', 'n.', '好奇心', 2],
  ['core:discipline', '自律', 'discipline', '/ˈdɪsəplɪn/', 'n.', '自律；纪律', 3],
  ['core:empathy', '共情', 'empathy', '/ˈɛmpəθi/', 'n.', '共情', 3],
  ['core:fatigue', '疲惫', 'fatigue', '/fəˈtiːɡ/', 'n.', '疲惫', 3, ['疲劳']],
  ['core:gratitude', '感激', 'gratitude', '/ˈɡrætɪtuːd/', 'n.', '感激', 3],
  ['core:harmony', '和谐', 'harmony', '/ˈhɑːrməni/', 'n.', '和谐', 2],
  ['core:intuition', '直觉', 'intuition', '/ˌɪntuˈɪʃən/', 'n.', '直觉', 3],
  ['core:legacy', '遗产', 'legacy', '/ˈlɛɡəsi/', 'n.', '遗产；遗留', 3, ['遗留']],
  ['core:milestone', '里程碑', 'milestone', '/ˈmaɪlstoʊn/', 'n.', '里程碑', 3],
  ['core:obstacle', '障碍', 'obstacle', '/ˈɑːbstəkəl/', 'n.', '障碍', 2],
  ['core:precision', '精确', 'precision', '/prɪˈsɪʒən/', 'n.', '精确度', 3, ['精准']],
  ['core:reputation', '声誉', 'reputation', '/ˌrɛpjəˈteɪʃən/', 'n.', '声誉', 3, ['口碑']],
  ['core:scarcity', '稀缺', 'scarcity', '/ˈskɛrsəti/', 'n.', '稀缺性', 4],
  ['core:strategy', '策略', 'strategy', '/ˈstrætədʒi/', 'n.', '策略', 2, ['战略']],
  ['core:clarity', '清晰', 'clarity', '/ˈklærəti/', 'n.', '清晰度', 3],
];

const TECH_ROWS: readonly CompactRow[] = [
  ['tech:idempotent', '幂等', 'idempotent', '/ˌaɪdɛmˈpoʊtənt/', 'adj.', '幂等的', 5, ['幂等性']],
  ['tech:backpressure', '背压', 'backpressure', '/ˈbækˌprɛʃər/', 'n.', '背压', 5],
  ['tech:latency', '延迟', 'latency', '/ˈleɪtənsi/', 'n.', '延迟', 4, ['延时']],
  ['tech:contention', '竞争', 'contention', '/kənˈtɛnʃən/', 'n.', '资源争用', 5, ['争用']],
  ['tech:invariant', '不变量', 'invariant', '/ɪnˈvɛriənt/', 'n.', '不变量', 5],
  ['tech:throughput', '吞吐量', 'throughput', '/ˈθruːpʊt/', 'n.', '吞吐量', 4, ['吞吐']],
  ['tech:reconcile', '调和', 'reconcile', '/ˈrɛkənsaɪl/', 'v.', '对账；状态调和', 5, ['对账']],
  ['tech:serialization', '序列化', 'serialization', '/ˌsɪriələˈzeɪʃən/', 'n.', '序列化', 4],
  ['tech:deterministic', '确定性', 'deterministic', '/dɪˌtɜːrmɪˈnɪstɪk/', 'adj.', '确定性的', 5],
  ['tech:ephemeral', '短暂', 'ephemeral', '/ɪˈfɛmərəl/', 'adj.', '短暂的；临时的', 5, ['瞬态']],
  ['tech:observability', '可观测性', 'observability', '/əbˌzɜːrvəˈbɪləti/', 'n.', '可观测性', 5],
  ['tech:orchestration', '编排', 'orchestration', '/ˌɔːrkɪˈstreɪʃən/', 'n.', '服务编排', 5],
  ['tech:concurrency', '并发', 'concurrency', '/kənˈkɜːrənsi/', 'n.', '并发', 4],
  ['tech:bottleneck', '瓶颈', 'bottleneck', '/ˈbɑːtəlnɛk/', 'n.', '瓶颈', 3],
  ['tech:amortized', '均摊', 'amortized', '/ˈæmərtaɪzd/', 'adj.', '均摊的', 5],
  ['tech:abstraction', '抽象', 'abstraction', '/æbˈstrækʃən/', 'n.', '抽象层', 4],
  ['tech:decouple', '解耦', 'decouple', '/diːˈkʌpəl/', 'v.', '解耦', 4],
  ['tech:refactor', '重构', 'refactor', '/riːˈfæktər/', 'v.', '重构', 4],
  ['tech:telemetry', '遥测', 'telemetry', '/təˈlɛmətri/', 'n.', '遥测数据', 5],
  ['tech:sharding', '分片', 'sharding', '/ˈʃɑːrdɪŋ/', 'n.', '分片', 5],
  ['tech:failover', '故障转移', 'failover', '/ˈfeɪloʊvər/', 'n.', '故障转移', 5, ['容灾切换']],
  ['tech:deadlock', '死锁', 'deadlock', '/ˈdɛdlɑːk/', 'n.', '死锁', 4],
  ['tech:mutex', '互斥锁', 'mutex', '/ˈmjuːtɛks/', 'n.', '互斥锁', 5],
  ['tech:heuristic', '启发式', 'heuristic', '/hjʊˈrɪstɪk/', 'adj.', '启发式的', 5],
  ['tech:cardinality', '基数', 'cardinality', '/ˌkɑːrdɪˈnæləti/', 'n.', '基数', 5],
  ['tech:partition', '分区', 'partition', '/pɑːrˈtɪʃən/', 'n.', '分区', 4],
  ['tech:replica', '副本', 'replica', '/ˈrɛplɪkə/', 'n.', '副本', 4],
  ['tech:quorum', '法定人数', 'quorum', '/ˈkwɔːrəm/', 'n.', '仲裁多数', 5, ['多数派']],
  ['tech:checkpoint', '检查点', 'checkpoint', '/ˈtʃɛkpɔɪnt/', 'n.', '检查点', 4],
  ['tech:throttle', '限流', 'throttle', '/ˈθrɑːtəl/', 'v.', '限流；节流', 4, ['节流']],
  ['tech:debounce', '防抖', 'debounce', '/diːˈbaʊns/', 'v.', '防抖', 4],
  ['tech:deprecated', '已弃用', 'deprecated', '/ˈdɛprəkeɪtɪd/', 'adj.', '已弃用的', 4, ['废弃']],
  ['tech:immutable', '不可变', 'immutable', '/ɪˈmjuːtəbəl/', 'adj.', '不可变的', 4],
  ['tech:asynchronous', '异步', 'asynchronous', '/eɪˈsɪŋkrənəs/', 'adj.', '异步的', 4],
  ['tech:middleware', '中间件', 'middleware', '/ˈmɪdəlwɛr/', 'n.', '中间件', 4],
  ['tech:payload', '载荷', 'payload', '/ˈpeɪloʊd/', 'n.', '有效载荷', 4],
  ['tech:fallback', '降级', 'fallback', '/ˈfɔːlbæk/', 'n.', '兜底；降级方案', 4, ['兜底']],
  ['tech:rollback', '回滚', 'rollback', '/ˈroʊlbæk/', 'n.', '回滚', 4],
  ['tech:propagate', '传播', 'propagate', '/ˈprɑːpəɡeɪt/', 'v.', '传播；透传', 5, ['透传']],
  ['tech:regression', '回归', 'regression', '/rɪˈɡrɛʃən/', 'n.', '回归缺陷', 4],
  ['tech:provision', '预配', 'provision', '/prəˈvɪʒən/', 'v.', '配置资源', 5, ['供给']],
  ['tech:sandbox', '沙箱', 'sandbox', '/ˈsændbɑːks/', 'n.', '沙箱', 3],
  ['tech:cache', '缓存', 'cache', '/kæʃ/', 'n.', '缓存', 3],
  ['tech:schema', '模式', 'schema', '/ˈskiːmə/', 'n.', '数据结构模式', 4],
  ['tech:endpoint', '端点', 'endpoint', '/ˈɛndpɔɪnt/', 'n.', '接口端点', 4],
  ['tech:overhead', '开销', 'overhead', '/ˈoʊvərhɛd/', 'n.', '额外开销', 4],
  ['tech:circuit-breaker', '熔断器', 'circuit breaker', '/ˈsɜːrkɪt ˈbreɪkər/', 'n.', '熔断器', 5, ['熔断']],
  ['tech:encapsulate', '封装', 'encapsulate', '/ɪnˈkæpsjuleɪt/', 'v.', '封装', 5],
];

const ECOM_ROWS: readonly CompactRow[] = [
  ['ecom:ergonomic', '人体工学', 'ergonomic', '/ˌɜːrɡəˈnɑːmɪk/', 'adj.', '人体工学的', 4],
  ['ecom:fulfillment', '履约', 'fulfillment', '/fʊlˈfɪlmənt/', 'n.', '订单履约', 4],
  ['ecom:chargeback', '拒付', 'chargeback', '/ˈtʃɑːrdʒbæk/', 'n.', '信用卡拒付', 5],
  ['ecom:conversion', '转化率', 'conversion', '/kənˈvɜːrʒən/', 'n.', '转化', 3, ['转化']],
  ['ecom:breathable', '透气', 'breathable', '/ˈbriːðəbəl/', 'adj.', '透气的', 3],
  ['ecom:inventory', '库存', 'inventory', '/ˈɪnvəntɔːri/', 'n.', '库存', 3],
  ['ecom:retention', '留存', 'retention', '/rɪˈtɛnʃən/', 'n.', '留存率', 4],
  ['ecom:procurement', '采购', 'procurement', '/prəˈkjʊrmənt/', 'n.', '采购', 4],
  ['ecom:durable', '耐用', 'durable', '/ˈdʊrəbəl/', 'adj.', '耐用的', 3],
  ['ecom:waterproof', '防水', 'waterproof', '/ˈwɔːtərpruːf/', 'adj.', '防水的', 2],
  ['ecom:lightweight', '轻便', 'lightweight', '/ˈlaɪtweɪt/', 'adj.', '轻便的', 3, ['轻量']],
  ['ecom:versatile', '多用途', 'versatile', '/ˈvɜːrsətəl/', 'adj.', '多功能的', 4, ['多功能']],
  ['ecom:packaging', '包装', 'packaging', '/ˈpækɪdʒɪŋ/', 'n.', '包装', 2],
  ['ecom:logistics', '物流', 'logistics', '/ləˈdʒɪstɪks/', 'n.', '物流', 3],
  ['ecom:warranty', '质保', 'warranty', '/ˈwɔːrənti/', 'n.', '质保；保修', 3, ['保修']],
  ['ecom:compliance', '合规', 'compliance', '/kəmˈplaɪəns/', 'n.', '合规性', 4],
  ['ecom:wholesale', '批发', 'wholesale', '/ˈhoʊlseɪl/', 'n.', '批发', 3],
  ['ecom:margin', '利润率', 'margin', '/ˈmɑːrdʒɪn/', 'n.', '毛利；利润率', 3, ['毛利']],
  ['ecom:merchandising', '商品陈列', 'merchandising', '/ˈmɜːrtʃəndaɪzɪŋ/', 'n.', '选品陈列', 5, ['选品']],
  ['ecom:customizable', '可定制', 'customizable', '/ˈkʌstəmaɪzəbəl/', 'adj.', '可定制的', 3],
  ['ecom:hypoallergenic', '低敏', 'hypoallergenic', '/ˌhaɪpoʊˌælərˈdʒɛnɪk/', 'adj.', '低致敏的', 6],
  ['ecom:biodegradable', '可降解', 'biodegradable', '/ˌbaɪoʊdɪˈɡreɪdəbəl/', 'adj.', '可生物降解的', 5],
  ['ecom:compact', '紧凑', 'compact', '/kəmˈpækt/', 'adj.', '小巧紧凑的', 3, ['小巧']],
  ['ecom:detachable', '可拆卸', 'detachable', '/dɪˈtætʃəbəl/', 'adj.', '可拆卸的', 4],
  ['ecom:rechargeable', '可充电', 'rechargeable', '/riːˈtʃɑːrdʒəbəl/', 'adj.', '可充电的', 3],
  ['ecom:slip-resistant', '防滑', 'slip-resistant', '/slɪp rɪˈzɪstənt/', 'adj.', '防滑的', 4],
  ['ecom:reimbursement', '赔付', 'reimbursement', '/ˌriːɪmˈbɜːrsmənt/', 'n.', '报销；赔付', 5],
  ['ecom:refund', '退款', 'refund', '/ˈriːfʌnd/', 'n.', '退款', 2],
  ['ecom:tariff', '关税', 'tariff', '/ˈtærɪf/', 'n.', '关税', 4],
  ['ecom:clearance', '清关', 'clearance', '/ˈklɪrəns/', 'n.', '清关；清仓', 4, ['清仓']],
  ['ecom:upsell', '追加销售', 'upsell', '/ˈʌpsɛl/', 'v.', '向上销售', 4],
  ['ecom:bundle', '套装', 'bundle', '/ˈbʌndəl/', 'n.', '捆绑套装', 3, ['组合装']],
  ['ecom:supplier', '供应商', 'supplier', '/səˈplaɪər/', 'n.', '供应商', 2],
  ['ecom:authentic', '正品', 'authentic', '/ɔːˈθɛntɪk/', 'adj.', '正品的；真实的', 3],
  ['ecom:aesthetic', '美感', 'aesthetic', '/ɛsˈθɛtɪk/', 'adj.', '审美的；颜值高的', 4, ['审美']],
  ['ecom:portable', '便携', 'portable', '/ˈpɔːrtəbəl/', 'adj.', '便携的', 3],
  ['ecom:foldable', '可折叠', 'foldable', '/ˈfoʊldəbəl/', 'adj.', '可折叠的', 3],
  ['ecom:eco-friendly', '环保', 'eco-friendly', '/ˌiːkoʊˈfrɛndli/', 'adj.', '环保的', 3],
  ['ecom:lead-time', '交期', 'lead-time', '/ˈliːd taɪm/', 'n.', '交付周期', 4, ['货期']],
  ['ecom:reorder', '复购', 'reorder', '/riːˈɔːrdər/', 'v.', '补货；复购', 3, ['补货']],
];

const ACADEMIC_ROWS: readonly CompactRow[] = [
  ['acad:mitigate', '缓解', 'mitigate', '/ˈmɪtɪɡeɪt/', 'v.', '缓解；减轻', 5],
  ['acad:corroborate', '佐证', 'corroborate', '/kəˈrɑːbəreɪt/', 'v.', '证实；佐证', 6],
  ['acad:empirical', '实证', 'empirical', '/ɪmˈpɪrɪkəl/', 'adj.', '实证的；经验的', 5],
  ['acad:paradigm', '范式', 'paradigm', '/ˈpærədaɪm/', 'n.', '范式', 5],
  ['acad:ubiquitous', '无处不在', 'ubiquitous', '/juːˈbɪkwɪtəs/', 'adj.', '普遍存在的', 6],
  ['acad:discrepancy', '差异', 'discrepancy', '/dɪˈskrɛpənsi/', 'n.', '差异；不一致', 5],
  ['acad:substantiate', '证实', 'substantiate', '/səbˈstænʃieɪt/', 'v.', '用证据证实', 6],
  ['acad:methodology', '方法论', 'methodology', '/ˌmɛθəˈdɑːlədʒi/', 'n.', '方法论', 4],
  ['acad:rigorous', '严谨', 'rigorous', '/ˈrɪɡərəs/', 'adj.', '严谨的', 5],
  ['acad:synthesis', '综合', 'synthesis', '/ˈsɪnθəsɪs/', 'n.', '综合；合成', 5],
  ['acad:conjecture', '猜想', 'conjecture', '/kənˈdʒɛktʃər/', 'n.', '猜想；推测', 5],
  ['acad:hypothesis', '假设', 'hypothesis', '/haɪˈpɑːθəsɪs/', 'n.', '假设', 4],
  ['acad:correlation', '相关性', 'correlation', '/ˌkɔːrəˈleɪʃən/', 'n.', '相关性', 4, ['相关']],
  ['acad:prevalent', '普遍', 'prevalent', '/ˈprɛvələnt/', 'adj.', '普遍流行的', 5],
  ['acad:compelling', '令人信服', 'compelling', '/kəmˈpɛlɪŋ/', 'adj.', '有说服力的', 4],
  ['acad:ambiguous', '模糊', 'ambiguous', '/æmˈbɪɡjuəs/', 'adj.', '含糊不清的', 4, ['歧义']],
  ['acad:inherent', '固有', 'inherent', '/ɪnˈhɪrənt/', 'adj.', '固有的', 5],
  ['acad:subsequent', '随后', 'subsequent', '/ˈsʌbsɪkwənt/', 'adj.', '随后的', 4, ['后续']],
  ['acad:preliminary', '初步', 'preliminary', '/prɪˈlɪmɪnɛri/', 'adj.', '初步的', 4],
  ['acad:comprehensive', '全面', 'comprehensive', '/ˌkɑːmprɪˈhɛnsɪv/', 'adj.', '全面的', 4],
  ['acad:plausible', '合理', 'plausible', '/ˈplɔːzəbəl/', 'adj.', '貌似合理的', 5],
  ['acad:elucidate', '阐明', 'elucidate', '/ɪˈluːsɪdeɪt/', 'v.', '阐明；解释', 6],
  ['acad:nuance', '细微差别', 'nuance', '/ˈnuːɑːns/', 'n.', '细微差别', 5],
  ['acad:paradox', '悖论', 'paradox', '/ˈpærədɑːks/', 'n.', '悖论', 4],
  ['acad:caveat', '警示', 'caveat', '/ˈkæviæt/', 'n.', '限定条件；警示', 6],
  ['acad:benchmark', '基准', 'benchmark', '/ˈbɛntʃmɑːrk/', 'n.', '基准测试', 4],
  ['acad:robust', '稳健', 'robust', '/roʊˈbʌst/', 'adj.', '稳健的；鲁棒的', 4, ['鲁棒']],
  ['acad:extrapolate', '外推', 'extrapolate', '/ɪkˈstræpəleɪt/', 'v.', '推断；外推', 6],
  ['acad:underlying', '潜在', 'underlying', '/ˌʌndərˈlaɪɪŋ/', 'adj.', '底层的；潜在的', 4, ['底层']],
  ['acad:exacerbate', '加剧', 'exacerbate', '/ɪɡˈzæsərbeɪt/', 'v.', '使恶化；加剧', 6],
  ['acad:facilitate', '促进', 'facilitate', '/fəˈsɪlɪteɪt/', 'v.', '促进；推动', 4],
  ['acad:fluctuate', '波动', 'fluctuate', '/ˈflʌktʃueɪt/', 'v.', '波动；起伏', 4],
  ['acad:implication', '含义', 'implication', '/ˌɪmplɪˈkeɪʃən/', 'n.', '深层含义；启示', 4, ['启示']],
  ['acad:intrinsic', '内在', 'intrinsic', '/ɪnˈtrɪnzɪk/', 'adj.', '内在的；本质的', 5],
  ['acad:legitimate', '正当', 'legitimate', '/ləˈdʒɪtəmət/', 'adj.', '合理的；正当的', 4],
  ['acad:pervasive', '渗透', 'pervasive', '/pərˈveɪsɪv/', 'adj.', '普遍渗透的', 5],
  ['acad:postulate', '假定', 'postulate', '/ˈpɑːstʃəleɪt/', 'v.', '假定；假设', 6],
  ['acad:pragmatic', '务实', 'pragmatic', '/præɡˈmætɪk/', 'adj.', '务实的', 5],
  ['acad:rationale', '依据', 'rationale', '/ˌræʃəˈnæl/', 'n.', '基本原理；依据', 5],
  ['acad:salient', '显著', 'salient', '/ˈseɪliənt/', 'adj.', '显著的；突出的', 6, ['突出']],
  ['acad:tentative', '试探性', 'tentative', '/ˈtɛntətɪv/', 'adj.', '暂定的；试探性的', 5, ['暂定']],
];

export const BUILTIN_PACKS: Readonly<Record<PackId, readonly WordEntry[]>> = {
  'core-zh-en': hydratePack('core-zh-en', CORE_ROWS),
  'domain-tech': hydratePack('domain-tech', TECH_ROWS),
  'domain-ecommerce': hydratePack('domain-ecommerce', ECOM_ROWS),
  'domain-academic': hydratePack('domain-academic', ACADEMIC_ROWS),
};

const ALL_ENTRIES: readonly WordEntry[] = [
  ...BUILTIN_PACKS['core-zh-en'],
  ...BUILTIN_PACKS['domain-tech'],
  ...BUILTIN_PACKS['domain-ecommerce'],
  ...BUILTIN_PACKS['domain-academic'],
];

const ENTRY_BY_ID = new Map<string, WordEntry>(ALL_ENTRIES.map((e) => [e.id, e]));

export function getAllEntries(): readonly WordEntry[] {
  return ALL_ENTRIES;
}

export function findEntryById(id: string): WordEntry | undefined {
  return ENTRY_BY_ID.get(id);
}

/**
 * Returns all currently active words from the enabled packs, filtering out
 * `FLOOR_EXCLUDED`, `USER_SUPPRESSED`, and unexpired `DORMANT` entries.
 */
export function getActiveEntries(
  enabledPacks: readonly PackId[],
  cards: Readonly<Record<string, FsrsCardState>>,
  nowMillis: number,
): WordEntry[] {
  const active: WordEntry[] = [];
  for (const packId of enabledPacks) {
    const pack = BUILTIN_PACKS[packId];
    if (!pack) continue;
    for (const entry of pack) {
      if (isCardDueForExposure(cards[entry.id], nowMillis)) {
        active.push(entry);
      }
    }
  }
  return active;
}

/**
 * Sorts lexicon entries for the Options Wordpack Manager (`tier` / `length` / `alpha` / `dormant`).
 */
export function sortEntries(
  entries: readonly WordEntry[],
  cards: Readonly<Record<string, FsrsCardState>>,
  sortBy: WordSortKey,
  nowMillis = Date.now(),
): WordEntry[] {
  const copy = [...entries];
  copy.sort((a, b) => {
    if (sortBy === 'tier') {
      if (a.tier !== b.tier) return a.tier - b.tier;
      return a.target.localeCompare(b.target);
    }
    if (sortBy === 'length') {
      if (a.target.length !== b.target.length) return a.target.length - b.target.length;
      return a.target.localeCompare(b.target);
    }
    if (sortBy === 'dormant') {
      const aDormant = dormancyDaysRemaining(cards[a.id] ?? {
        stabilityDays: 0,
        difficulty: 5,
        reps: 0,
        lapses: 0,
        lastReviewMillis: 0,
        dueMillis: 0,
        status: 'ACTIVE',
      }, nowMillis);
      const bDormant = dormancyDaysRemaining(cards[b.id] ?? {
        stabilityDays: 0,
        difficulty: 5,
        reps: 0,
        lapses: 0,
        lastReviewMillis: 0,
        dueMillis: 0,
        status: 'ACTIVE',
      }, nowMillis);
      if ((bDormant > 0) !== (aDormant > 0)) return bDormant > 0 ? 1 : -1;
      if (bDormant !== aDormant) return bDormant - aDormant;
      return a.target.localeCompare(b.target);
    }
    return a.target.localeCompare(b.target);
  });
  return copy;
}
