package io.mixread.core.engine

import java.util.Arrays

/**
 * Pure-Kotlin, zero-dependency 1:1 BMP Traditional-to-Simplified character normalizer (875 pairs).
 *
 * Guarantees `normalize(text).length == text.length` so UTF-16 match offsets remain exact in
 * original chapter coordinates, and returns the original `text` instance with zero allocation
 * when no Traditional character is present. Covers mixed-script web novels (e.g. `随後` -> `随后`,
 * `隨` -> `随`, `門鈴` -> `门铃`, `偸` -> `偷`).
 */
object MixReadTradSimp {
    private const val TRAD_CHARS =
        "丟並乾亂亞佇佈佔併來侖侶俁係倀倆倉個們倖倫偉側偵偸偺偽傑傖傘備傢傭傯傳傴債傷傾僅僇僑僕僣僥僨僱價儀儂億儈儉儐儔儕儘償優儲儷儹儺儻儼兇兌兒兗內兩冊凍凜凱別刪剄則剋剗剛剝剟剳創劃劇劉劊劌劍劑勁動務勝勞勢勩勳勵勸勻匯區協卻厙厭厲參叢吳吶呂問啓啞啟喚喪喫喬單喲嗆嗎嗚嘆嘔嘖嘗嘩嘯嚇嚥嚴囁囂囉囑國圍園圓圖團執堅堯報場塊塵壇壓壘壞壩壯壺壽夠夥夾奧奪奮妝妳婦媽學實寧審寫寬寵寶將專尋對導尷屆屍屢層屬岡島峽崗嶺嶽帥師帳帶幀幣幫幾庫廁廂廚廟廠廢廣廳張強彈彌彎後徑從復徹恥悅悶惡惱態慘慟慮慶慾憂憊憐憑憤憫憲憶懇應懶懷懸懼戀戰戲戶拋挾掃掙掛揚換搖搶摺撥撫撲擁擇擊擋擔據擬擰擱擴擺擾攔攝攤敗敘敵數斷於昇時晉晝暉暢曆曉曬書會朧東條棄棧楊楓業榮構槍樂樓標樞樣樹橋機橫檔檢檯檻櫃櫥櫻欄權歎歐歡歲歷歸殘殞殺殼毀氈氣汙決沒況洩涼淒淚淨淩減湊湯準溝溫溼滅漢潔潛潤澤濕濘濟濾瀾灑灘灣災為烏無煉煙燈燒燙營燦燭爍爐爛爭爺爾牆牠牽犧猶獄獎獨獲獵獸獻現瑪環產畝畢畫異當疇疊瘋癢癥發皺盜監盤盧眾睏睜瞇瞞矚矯確碼磚祕禦禪禮稅種稱穀積穩窪窮窯窺竄竊競筆箋節範築簡簽簾籃籌籠籤紀約紅紋納純紙級紛紮細終組結絕絡給統絲綁經綜綠維綱網綴緊緒線緝緣編縛縣縫縮縱總織繞繩繪繫繼續纖纜罰罷羅羨義習聖聯聰聲聳職聽肅脈脫脹腎腦腳膽臉臥臨臺與興舉舊艙艦艱茲華萬葉蓋蕩蕪蕭薩藉藍藥蘭處號虧蝕蟲蠟術衛衝裏補裝裡製褲褻襯襲覆見規視親覺覽觀觸訊討訓託記訝訟訪設許訴註評詞試詩話該詳誇誌認語誤說誰課調談請諒論諦諷謀謂謐謙講謝謠謹譁證識譜譯議護讀變讓讚豈豎豐豬貓貝負財貧貨販責貴買貸費貼貿賀資賊賓賞賠賢賣賦質賬賴賺購賽贈贊贏贓贖趕趨跡踐蹤躍車軌軍軒軟較輔輕輛輝輩輪輯輸輿轉辦辭辯農迴這連週進遊運過達遙遞遠適遲遷選遺邁還邊邏郵鄉醜醫釋釐針釣鈴銀銅銳銷鋁鋒鋼錄錢錦錨錫錯錶鍊鍋鍵鎖鎧鎮鏈鏡鏽鐘鐵鑰鑽長門閃閉開閒間閣閱關闢陣陰陽隊階際隨險隱隻雖雙雞離難雲電霧靄靈靜響頂項順須預頓領頭頷頸頻顆題額顏願顛類顧顫顯風颱飄飛飯飲飽飾餅養餓餘餡館馬馮馳馴駁駐駕駛駭騎騙騰騷驅驗驚驛驟髒體髮鬆鬍鬚鬥鬧鬱魚鮮鳥鳳鳴鴨鴻鵝鶴鷹鹹鹼鹽麗麵麼黃點黨齊齋齒齡龍龜"

    private const val SIMP_CHARS =
        "丢并干乱亚伫布占并来仑侣俣系伥俩仓个们幸伦伟侧侦偷咱伪杰伧伞备家佣偬传伛债伤倾仅戮侨仆僭侥偾雇价仪侬亿侩俭摈俦侪尽偿优储俪攒傩傥俨凶兑儿兖内两册冻凛凯别删刭则克铲刚剥掇札创划剧刘刽刿剑剂劲动务胜劳势勚勋励劝匀汇区协却厍厌厉参丛吴呐吕问启哑启唤丧吃乔单哟呛吗呜叹呕啧尝哗啸吓咽严嗫嚣啰嘱国围园圆图团执坚尧报场块尘坛压垒坏坝壮壶寿够伙夹奥夺奋妆你妇妈学实宁审写宽宠宝将专寻对导尴届尸屡层属冈岛峡岗岭岳帅师账带帧币帮几库厕厢厨庙厂废广厅张强弹弥弯后径从复彻耻悦闷恶恼态惨恸虑庆欲忧惫怜凭愤悯宪忆恳应懒怀悬惧恋战戏户抛挟扫挣挂扬换摇抢折拨抚扑拥择击挡担据拟拧搁扩摆扰拦摄摊败叙敌数断于升时晋昼晖畅历晓晒书会胧东条弃栈杨枫业荣构枪乐楼标枢样树桥机横档检台槛柜橱樱栏权叹欧欢岁历归残殒杀壳毁毡气污决没况泄凉凄泪净凌减凑汤准沟温湿灭汉洁潜润泽湿泞济滤澜洒滩湾灾为乌无炼烟灯烧烫营灿烛烁炉烂争爷尔墙它牵牺犹狱奖独获猎兽献现玛环产亩毕画异当畴叠疯痒症发皱盗监盘卢众困睁眯瞒瞩矫确码砖秘御禅礼税种称谷积稳洼穷窑窥窜窃竞笔笺节范筑简签帘篮筹笼签纪约红纹纳纯纸级纷扎细终组结绝络给统丝绑经综绿维纲网缀紧绪线缉缘编缚县缝缩纵总织绕绳绘系继续纤缆罚罢罗羡义习圣联聪声耸职听肃脉脱胀肾脑脚胆脸卧临台与兴举旧舱舰艰兹华万叶盖荡芜萧萨借蓝药兰处号亏蚀虫蜡术卫冲里补装里制裤亵衬袭复见规视亲觉览观触讯讨训托记讶讼访设许诉注评词试诗话该详夸志认语误说谁课调谈请谅论谛讽谋谓谧谦讲谢谣谨哗证识谱译议护读变让赞岂竖丰猪猫贝负财贫货贩责贵买贷费贴贸贺资贼宾赏赔贤卖赋质账赖赚购赛赠赞赢赃赎赶趋迹践踪跃车轨军轩软较辅轻辆辉辈轮辑输舆转办辞辩农回这连周进游运过达遥递远适迟迁选遗迈还边逻邮乡丑医释厘针钓铃银铜锐销铝锋钢录钱锦锚锡错表链锅键锁铠镇链镜锈钟铁钥钻长门闪闭开闲间阁阅关辟阵阴阳队阶际随险隐只虽双鸡离难云电雾霭灵静响顶项顺须预顿领头颔颈频颗题额颜愿颠类顾颤显风台飘飞饭饮饱饰饼养饿余馅馆马冯驰驯驳驻驾驶骇骑骗腾骚驱验惊驿骤脏体发松胡须斗闹郁鱼鲜鸟凤鸣鸭鸿鹅鹤鹰咸碱盐丽面么黄点党齐斋齿龄龙龟"

    private val tradArray = TRAD_CHARS.toCharArray()
    private val simpArray = SIMP_CHARS.toCharArray()
    private val minTrad = tradArray[0]
    private val maxTrad = tradArray[tradArray.lastIndex]

    fun toSimplifiedChar(ch: Char): Char {
        if (ch < minTrad || ch > maxTrad) return ch
        val idx = Arrays.binarySearch(tradArray, ch)
        return if (idx >= 0) simpArray[idx] else ch
    }

    fun normalize(text: String): String {
        var firstChanged = -1
        for (i in text.indices) {
            val ch = text[i]
            if (toSimplifiedChar(ch) != ch) {
                firstChanged = i
                break
            }
        }
        if (firstChanged < 0) return text
        val chars = text.toCharArray()
        for (i in firstChanged until chars.size) {
            chars[i] = toSimplifiedChar(chars[i])
        }
        return String(chars)
    }
}
