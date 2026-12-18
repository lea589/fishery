package cn.fishery.modules.knowledge;

import org.junit.jupiter.api.condition.EnabledIfSystemProperty;

// Explicit opt-in only. Uses real MinerU, DashScope and DeepSeek with two synthetic documents.
@EnabledIfSystemProperty(named="fishery.liveAcceptance",matches="true")
class M09LiveAcceptanceIT extends AcceptanceFlow {}
