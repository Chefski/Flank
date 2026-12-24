#!/usr/bin/env python3
"""Flank's App Store text in every language, and a check of Apple's limits.

    ./metadata.py          check and print a summary
    ./metadata.py --json   print everything as JSON

Search only reads the name, subtitle and keywords, and already combines their words. So a
word appears once across the three, and keywords are separated by commas without spaces.
The description and promotional text are for people, not for search.

Riot's fan project policy bars its trademarks without a licence, so keep Valorant out of the name.
The subtitle only says which game the app covers.
"""
import json
import re
import sys

LIMITS = {"name": 30, "subtitle": 30, "keywords": 100, "promo": 170, "description": 4000, "whatsNew": 4000}

URLS = {
    "support": "https://chef.ski",
    "privacy": "https://chef.ski/flank-privacy-policy",
    "terms": "https://chef.ski/flank-terms-conditions",
}

# Riot asks community projects to carry this notice.
RIOT = (
    "Flank isn't endorsed by Riot Games and doesn't reflect the views or opinions of Riot Games or anyone "
    "officially involved in producing or managing Riot Games properties. Riot Games, VALORANT and all associated "
    "properties are trademarks or registered trademarks of Riot Games, Inc."
)

ENGLISH = {
    "name": "Flank: Esports Live Scores",
    "subtitle": "Valorant Stats & Schedule",
    "promo": "VCT 2027 Kickoff starts in January. Add your favourite teams to get a reminder before they play, "
    "then follow every map with live scores, stats and round replays.",
    "description": """Follow pro Valorant from the first pick to the last round. Flank brings live scores, schedules, results, stats and brackets for VCT, Challengers, Game Changers and more into one fast iPhone app.

Free, with no ads, no account and no tracking.

LIVE SCORES AND RESULTS
• Live scores that update on their own
• Map picks, vetoes and the score of every map
• Upcoming matches in your own time zone
• Links to streams and VODs

REPLAY EVERY ROUND
• Kills round by round, with player positions on the map
• How each round was won: elimination, detonation or defuse
• Economy for each team

NEVER MISS YOUR TEAM
• Reminders before your favourite teams play
• Home Screen widgets for the next match and live scores
• Add any match to your calendar
• Favourites sync across your devices with iCloud

STATS THAT GO DEEP
• Rating, ACS, K/D/A and more for each player on every map
• Player and team profiles with match history
• Team win rates on every map, on attack and defence

EVENTS, RANKINGS AND NEWS
• Playoff brackets, group standings and stages
• Team rankings for Americas, EMEA, Pacific, China and more
• The latest Valorant esports news

Match data comes from VLR.GG.

Questions or ideas? Write to patryk@chef.ski.""",
    "whatsNew": """A whole new Flank.

• New design: a cleaner, rounder look on every screen, with smoother animations.
• New app icon.
• Spoiler-free mode: hide results until you ask for them. Turn it on in Settings.
• Follow live scores on your Lock Screen with Live Activities.
• Made for iPhone Duo: see a list and the page you opened side by side.
• Player photos in match line-ups.
• Many small fixes to scrolling, search and animations.

Enjoying Flank? A rating on the App Store helps other Valorant fans find it.""",
    "terms": "Terms of Service",
    "privacy": "Privacy Policy",
}


def american(text):
    for a, b in {"favourite": "favorite", "Favourites": "Favorites", "defence": "defense", "line-ups": "lineups"}.items():
        text = text.replace(a, b)
    return text


LOCALES = {
    "English (U.K.)": ENGLISH
    | {"keywords": "vct,vlr,gg,match,results,bracket,tracker,news,rankings,teams,players,widget,tournament,champions,pro"},
    "English (U.S.)": {k: american(v) for k, v in ENGLISH.items()}
    | {"keywords": "vct,vlr,gg,matches,bracket,tracker,news,ranking,team,player,widget,masters,champions,kickoff,pro,map"},
    "Portuguese (Brazil)": {
        "name": "Flank: Esports ao vivo",
        "subtitle": "Valorant: placar, jogos, stats",
        "keywords": "vct,vlr,gg,partidas,resultados,agenda,ranking,times,campeonato,notícias,tracker,chaves,vava,hoje",
        "promo": "O VCT 2027 Kickoff começa em janeiro. Adicione seus times favoritos para receber um lembrete antes "
        "dos jogos e acompanhe cada mapa com placar ao vivo e stats.",
        "description": """Acompanhe o cenário profissional de Valorant do primeiro pick ao último round. O Flank reúne placar ao vivo, agenda, resultados, estatísticas e chaves do VCT, Challengers, Game Changers e muito mais em um só app para iPhone.

Grátis, sem anúncios, sem conta e sem rastreamento.

PLACAR AO VIVO E RESULTADOS
• Placar que se atualiza sozinho
• Picks, vetos e o placar de cada mapa
• Próximas partidas no seu fuso horário
• Links para transmissões e VODs

REVEJA CADA ROUND
• Abates round a round, com a posição dos jogadores no mapa
• Como cada round foi vencido: eliminação, detonação ou desarme
• Economia de cada time

NÃO PERCA SEU TIME
• Lembretes antes dos jogos dos seus times favoritos
• Widgets com a próxima partida e o placar ao vivo
• Adicione qualquer partida ao calendário
• Favoritos sincronizados pelo iCloud

ESTATÍSTICAS COMPLETAS
• Rating, ACS, K/D/A e mais de cada jogador em cada mapa
• Perfis de jogadores e times com histórico de partidas
• Taxa de vitória dos times em cada mapa, no ataque e na defesa

EVENTOS, RANKINGS E NOTÍCIAS
• Chaves de playoffs, tabelas de grupos e fases
• Ranking de times do Brasil, Américas, EMEA, Pacífico, China e mais
• As últimas notícias do Valorant competitivo

O app está em inglês. Os dados das partidas vêm do VLR.GG.

Dúvidas ou ideias? Escreva para patryk@chef.ski.""",
        "whatsNew": """Um Flank totalmente novo.

• Novo design: visual mais limpo e arredondado em todas as telas, com animações mais suaves.
• Novo ícone do app.
• Modo sem spoilers: esconda os resultados até você querer vê-los. Ative “Spoiler-free” nos ajustes do app.
• Acompanhe o placar ao vivo na Tela Bloqueada com as Atividades ao Vivo.
• Feito para o iPhone Duo: veja a lista e a página aberta lado a lado.
• Fotos dos jogadores nas escalações.
• Várias pequenas correções de rolagem, busca e animações.

Está gostando do Flank? Uma avaliação na App Store ajuda outros fãs de Valorant a encontrar o app.""",
        "terms": "Termos de serviço",
        "privacy": "Política de privacidade",
    },
    "Turkish": {
        "name": "Flank: Esports Canlı Skor",
        "subtitle": "Valorant maçları ve fikstür",
        "keywords": "vct,vlr,gg,maç,sonuç,istatistik,turnuva,takım,sıralama,haber,espor,oyuncu,takvim,tracker,valo,bugün",
        "promo": "VCT 2027 Kickoff ocak ayında başlıyor. Favori takımlarını ekle, maçlarından önce hatırlatma al ve her "
        "haritayı canlı skor ve istatistiklerle takip et.",
        "description": """Profesyonel Valorant'ı ilk harita seçiminden son raunda kadar takip et. Flank; VCT, Challengers, Game Changers ve daha fazlasının canlı skorlarını, fikstürünü, sonuçlarını, istatistiklerini ve turnuva ağaçlarını tek bir iPhone uygulamasında toplar.

Ücretsiz, reklamsız, hesap gerektirmez ve seni izlemez.

CANLI SKORLAR VE SONUÇLAR
• Kendiliğinden güncellenen canlı skorlar
• Harita seçimleri, yasaklar ve her haritanın skoru
• Yaklaşan maçlar kendi saat diliminde
• Yayın ve maç videosu bağlantıları

HER RAUNDU YENİDEN İZLE
• Raunt raunt öldürmeler, oyuncuların haritadaki konumlarıyla
• Her raundun nasıl kazanıldığı: eleme, patlama veya imha
• Takımların ekonomisi

TAKIMINI KAÇIRMA
• Favori takımların oynamadan önce hatırlatma
• Sıradaki maç ve canlı skor için ana ekran araç takımları
• Maçları takvimine ekle
• Favoriler iCloud ile cihazların arasında eşitlenir

AYRINTILI İSTATİSTİKLER
• Her oyuncunun her haritadaki Rating, ACS, K/D/A ve diğer değerleri
• Maç geçmişiyle oyuncu ve takım profilleri
• Takımların her haritada saldırı ve savunma kazanma oranları

ETKİNLİKLER, SIRALAMALAR VE HABERLER
• Playoff ağaçları, grup tabloları ve aşamalar
• Amerika, EMEA, Pasifik, Çin ve diğer bölgelerin takım sıralamaları
• En son Valorant espor haberleri

Uygulama İngilizcedir. Maç verileri VLR.GG'den gelir.

Soru veya önerin mi var? patryk@chef.ski adresine yaz.""",
        "whatsNew": """Yepyeni bir Flank.

• Yeni tasarım: her ekranda daha sade, daha yuvarlak bir görünüm ve daha akıcı animasyonlar.
• Yeni uygulama simgesi.
• Spoiler'sız mod: sonuçlar sen isteyene kadar gizli kalır. Uygulamanın ayarlarından “Spoiler-free” seçeneğini aç.
• Canlı Etkinlikler ile skorları Kilitli Ekran’da anlık olarak takip edin.
• iPhone Duo'ya uygun: listeyi ve açtığın sayfayı yan yana gör.
• Maç kadrolarında oyuncu fotoğrafları.
• Kaydırma, arama ve animasyonlarda birçok küçük düzeltme.

Flank'i beğendin mi? App Store'da vereceğin bir puan, diğer Valorant hayranlarının uygulamayı bulmasına yardımcı olur.""",
        "terms": "Hizmet Koşulları",
        "privacy": "Gizlilik Politikası",
    },
    "Chinese (Simplified)": {
        "name": "Flank: 电竞实时比分",
        "subtitle": "无畏契约 Valorant VCT 赛程、数据与排名",
        "keywords": "瓦罗兰特,瓦,vlr,gg,esports,赛事,战队,选手,比赛,赛果,积分榜,新闻,冠军赛,大师赛,对阵图,小组件,电子竞技,提醒,职业联赛,战绩",
        "promo": "VCT 2027 Kickoff 将于一月开赛。收藏你喜欢的战队，开赛前收到提醒，并通过实时比分、数据和回合回放关注每一张地图。",
        "description": """从第一张地图到最后一回合，全程关注《无畏契约》（Valorant）职业赛事。Flank 将 VCT、Challengers、Game Changers 等赛事的实时比分、赛程、赛果、数据和对阵图汇集在一个 iPhone 应用中。

免费，无广告，无需注册账号，不追踪用户。

实时比分与赛果
• 实时比分自动更新
• 地图选择、禁用以及每张地图的比分
• 以你所在时区显示即将开始的比赛
• 比赛直播与录像链接

逐回合回放
• 逐回合查看击杀，以及选手在地图上的位置
• 每回合的获胜方式：歼灭、引爆或拆除
• 双方经济情况

不错过你的战队
• 收藏战队开赛前提醒
• 主屏幕小组件显示下一场比赛和实时比分
• 将比赛添加到日历
• 收藏通过 iCloud 在设备间同步

深入的数据
• 每位选手在每张地图上的 Rating、ACS、K/D/A 等数据
• 选手与战队资料及比赛记录
• 战队在每张地图上的进攻与防守胜率

赛事、排名与新闻
• 季后赛对阵图、小组积分榜与赛事阶段
• 美洲、EMEA、太平洋、中国等赛区的战队排名
• 最新的无畏契约电竞新闻

应用界面为英文。比赛数据来自 VLR.GG。

有问题或建议？请发送邮件至 patryk@chef.ski。""",
        "whatsNew": """全新的 Flank。

• 全新设计：每个页面都更简洁、更圆润，动画更流畅。
• 全新应用图标。
• 防剧透模式：比赛结果会先隐藏，想看时再显示。可在应用设置中打开“Spoiler-free”。
• 通过实时活动在锁定屏幕上查看实时比分。
• 适配 iPhone Duo：列表和打开的页面并排显示。
• 比赛阵容中加入选手照片。
• 修复了滚动、搜索和动画方面的许多小问题。

喜欢 Flank 吗？在 App Store 评分可以帮助更多无畏契约粉丝发现它。""",
        "terms": "服务条款",
        "privacy": "隐私政策",
    },
    "Chinese (Traditional)": {
        "name": "Flank: 電競即時比分",
        "subtitle": "特戰英豪 Valorant VCT 賽程、數據與排名",
        "keywords": "瓦羅蘭,vlr,gg,esports,賽事,戰隊,選手,比賽,賽果,積分榜,新聞,冠軍賽,大師賽,對戰表,小工具,電子競技,提醒,職業聯賽,戰績",
        "promo": "VCT 2027 Kickoff 將於一月開賽。收藏你喜歡的戰隊，開賽前收到提醒，並透過即時比分、數據和回合重播關注每一張地圖。",
        "description": """從第一張地圖到最後一回合，全程關注《特戰英豪》（Valorant）職業賽事。Flank 將 VCT、Challengers、Game Changers 等賽事的即時比分、賽程、賽果、數據和對戰表集中在一個 iPhone App 中。

免費，無廣告，不需註冊帳號，不追蹤使用者。

即時比分與賽果
• 即時比分自動更新
• 地圖選擇、禁用以及每張地圖的比分
• 以你所在的時區顯示即將開始的比賽
• 比賽直播與影片連結

逐回合重播
• 逐回合查看擊殺，以及選手在地圖上的位置
• 每回合的獲勝方式：殲滅、引爆或拆除
• 雙方經濟狀況

不錯過你的戰隊
• 收藏戰隊開賽前提醒
• 主畫面小工具顯示下一場比賽和即時比分
• 將比賽加入行事曆
• 收藏透過 iCloud 在裝置間同步

深入的數據
• 每位選手在每張地圖上的 Rating、ACS、K/D/A 等數據
• 選手與戰隊資料及比賽紀錄
• 戰隊在每張地圖上的進攻與防守勝率

賽事、排名與新聞
• 季後賽對戰表、分組積分榜與賽事階段
• 美洲、EMEA、太平洋、中國等賽區的戰隊排名
• 最新的特戰英豪電競新聞

App 介面為英文。比賽資料來自 VLR.GG。

有問題或建議？歡迎來信 patryk@chef.ski。""",
        "whatsNew": """全新的 Flank。

• 全新設計：每個畫面都更簡潔、更圓潤，動畫更流暢。
• 全新 App 圖像。
• 防劇透模式：比賽結果會先隱藏，想看時再顯示。可在 App 設定中開啟「Spoiler-free」。
• 透過即時動態在鎖定畫面上追蹤即時比分。
• 支援 iPhone Duo：列表和開啟的頁面並排顯示。
• 比賽陣容中加入選手照片。
• 修正了捲動、搜尋和動畫方面的許多小問題。

喜歡 Flank 嗎？在 App Store 評分可以幫助更多特戰英豪粉絲發現它。""",
        "terms": "服務條款",
        "privacy": "隱私權政策",
    },
    "Korean": {
        "name": "Flank: e스포츠 실시간 스코어",
        "subtitle": "발로란트 Valorant VCT 일정, 통계",
        "keywords": "vlr,gg,경기,결과,순위,랭킹,팀,선수,대진표,뉴스,퍼시픽,챔피언스,마스터스,위젯,알림,발로,이스포츠,esports,중계,대회,프로",
        "promo": "VCT 2027 킥오프가 1월에 시작됩니다. 좋아하는 팀을 추가해 경기 전에 알림을 받고, 실시간 스코어와 통계, 라운드 리플레이로 모든 맵을 따라가세요.",
        "description": """첫 맵 선택부터 마지막 라운드까지, 프로 발로란트를 따라가세요. Flank는 VCT, 챌린저스, 게임 체인저스 등 대회의 실시간 스코어, 일정, 결과, 통계, 대진표를 하나의 iPhone 앱에 담았습니다.

무료이며 광고, 계정, 추적이 없습니다.

실시간 스코어와 결과
• 자동으로 업데이트되는 실시간 스코어
• 맵 픽과 밴, 맵별 스코어
• 내 시간대로 표시되는 예정 경기
• 방송 및 다시보기 링크

모든 라운드 리플레이
• 맵 위 선수 위치와 함께 보는 라운드별 킬
• 라운드 승리 방식: 섬멸, 폭발, 해체
• 팀별 이코노미

우리 팀 경기를 놓치지 마세요
• 좋아하는 팀의 경기 전 알림
• 다음 경기와 실시간 스코어를 보여 주는 홈 화면 위젯
• 캘린더에 경기 추가
• iCloud로 기기 간 즐겨찾기 동기화

깊이 있는 통계
• 맵별 선수 Rating, ACS, K/D/A 등
• 경기 기록이 담긴 선수 및 팀 프로필
• 맵별 팀 공격 및 수비 승률

대회, 순위, 뉴스
• 플레이오프 대진표, 조별 순위, 스테이지
• 아메리카스, EMEA, 퍼시픽, 중국 등 지역별 팀 순위
• 최신 발로란트 e스포츠 뉴스

앱은 영어로 제공됩니다. 경기 데이터 출처는 VLR.GG입니다.

질문이나 의견은 patryk@chef.ski로 보내 주세요.""",
        "whatsNew": """완전히 새로워진 Flank.

• 새로운 디자인: 모든 화면이 더 깔끔하고 둥글어졌으며 애니메이션이 더 부드러워졌습니다.
• 새로운 앱 아이콘.
• 스포일러 방지 모드: 원할 때까지 경기 결과를 숨깁니다. 앱 설정에서 ‘Spoiler-free’를 켜세요.
• 실시간 현황으로 잠금 화면에서 경기 점수를 실시간으로 확인하세요.
• iPhone Duo 지원: 목록과 열어 본 페이지를 나란히 볼 수 있습니다.
• 경기 라인업에 선수 사진 추가.
• 스크롤, 검색, 애니메이션의 여러 작은 문제 수정.

Flank가 마음에 드시나요? App Store 평가는 다른 발로란트 팬이 앱을 찾는 데 도움이 됩니다.""",
        "terms": "서비스 약관",
        "privacy": "개인정보 처리방침",
    },
    "Japanese": {
        "name": "Flank: eスポーツのライブスコア",
        "subtitle": "Valorant VCTの日程・成績・速報",
        "keywords": "vlr,gg,ヴァロラント,ヴァロ,試合,結果,順位,ランキング,チーム,選手,トーナメント,ニュース,通知,ウィジェット,大会,esports,プロ,統計,対戦表",
        "promo": "VCT 2027 Kickoffは1月開幕。好きなチームを登録して試合前にリマインダーを受け取り、ライブスコア、スタッツ、ラウンドリプレイですべてのマップを追いかけよう。",
        "description": """最初のマップピックから最後のラウンドまで、プロのValorantを追いかけよう。FlankはVCT、Challengers、Game Changersなどの大会のライブスコア、日程、結果、スタッツ、トーナメント表をひとつのiPhoneアプリにまとめました。

無料。広告なし、アカウント不要、トラッキングなし。

ライブスコアと結果
• 自動で更新されるライブスコア
• マップのピックとBAN、各マップのスコア
• これからの試合をお使いの地域の時刻で表示
• 配信とアーカイブ動画へのリンク

すべてのラウンドをリプレイ
• マップ上の選手の位置とともに、ラウンドごとのキルを確認
• ラウンドの決着：殲滅、爆発、解除
• 両チームのエコノミー

応援するチームを見逃さない
• お気に入りチームの試合前にリマインダー
• 次の試合とライブスコアのホーム画面ウィジェット
• 試合をカレンダーに追加
• お気に入りはiCloudでデバイス間を同期

詳しいスタッツ
• マップごとの選手のRating、ACS、K/D/Aなど
• 試合履歴つきの選手とチームのプロフィール
• マップごとのチームの攻撃と防衛の勝率

大会、ランキング、ニュース
• プレーオフのトーナメント表、グループ順位、ステージ
• Americas、EMEA、Pacific、中国などの地域別チームランキング
• Valorant eスポーツの最新ニュース

アプリの表示は英語です。試合データの提供元はVLR.GGです。

ご質問やご意見は patryk@chef.ski までお寄せください。""",
        "whatsNew": """まったく新しいFlank。

• 新しいデザイン：すべての画面がよりすっきりと丸みのある見た目になり、アニメーションもなめらかに。
• 新しいアプリアイコン。
• ネタバレ防止モード：見たいときまで試合結果を隠せます。アプリの設定で「Spoiler-free」をオンにしてください。
• ライブアクティビティでロック画面から試合のスコアをリアルタイムで確認できます。
• iPhone Duoに対応：一覧と開いたページを並べて表示。
• 試合のラインナップに選手の写真を追加。
• スクロール、検索、アニメーションの細かな不具合を多数修正。

Flankを気に入っていただけましたか？App Storeでの評価は、ほかのValorantファンがアプリを見つける助けになります。""",
        "terms": "利用規約",
        "privacy": "プライバシーポリシー",
    },
    "Vietnamese": {
        "name": "Flank: Tỷ số Esports",
        "subtitle": "Lịch đấu & thống kê Valorant",
        "keywords": "vct,vlr,gg,trực tiếp,kết quả,trận,đội,tuyển thủ,bảng xếp hạng,giải,tin tức,esport,nhánh,hôm nay,valo",
        "promo": "VCT 2027 Kickoff khởi tranh vào tháng 1. Thêm đội yêu thích để được nhắc trước trận đấu và theo dõi từng "
        "bản đồ với tỷ số trực tiếp và thống kê.",
        "description": """Theo dõi Valorant chuyên nghiệp từ lượt chọn bản đồ đầu tiên đến vòng đấu cuối cùng. Flank gom tỷ số trực tiếp, lịch đấu, kết quả, thống kê và nhánh đấu của VCT, Challengers, Game Changers và nhiều giải khác vào một ứng dụng iPhone.

Miễn phí, không quảng cáo, không cần tài khoản, không theo dõi người dùng.

TỶ SỐ TRỰC TIẾP VÀ KẾT QUẢ
• Tỷ số trực tiếp tự động cập nhật
• Lượt chọn, cấm bản đồ và tỷ số từng bản đồ
• Các trận sắp tới theo múi giờ của bạn
• Liên kết đến luồng phát trực tiếp và video xem lại

XEM LẠI TỪNG VÒNG ĐẤU
• Các mạng hạ gục theo từng vòng, kèm vị trí tuyển thủ trên bản đồ
• Cách mỗi vòng được thắng: loại bỏ, kích nổ hoặc gỡ spike
• Kinh tế của mỗi đội

KHÔNG BỎ LỠ ĐỘI CỦA BẠN
• Nhắc nhở trước khi đội yêu thích thi đấu
• Tiện ích màn hình chính cho trận tiếp theo và tỷ số trực tiếp
• Thêm trận đấu vào lịch
• Đồng bộ đội yêu thích qua iCloud

THỐNG KÊ CHI TIẾT
• Rating, ACS, K/D/A và hơn thế của từng tuyển thủ trên mỗi bản đồ
• Hồ sơ tuyển thủ và đội cùng lịch sử thi đấu
• Tỷ lệ thắng của đội trên mỗi bản đồ khi tấn công và phòng thủ

GIẢI ĐẤU, XẾP HẠNG VÀ TIN TỨC
• Nhánh playoff, bảng điểm vòng bảng và các giai đoạn
• Xếp hạng đội tại châu Mỹ, EMEA, Thái Bình Dương, Trung Quốc và các khu vực khác
• Tin tức Valorant esports mới nhất

Ứng dụng dùng tiếng Anh. Dữ liệu trận đấu lấy từ VLR.GG.

Có câu hỏi hoặc ý tưởng? Hãy viết cho patryk@chef.ski.""",
        "whatsNew": """Một Flank hoàn toàn mới.

• Thiết kế mới: gọn gàng, bo tròn hơn trên mọi màn hình, cùng hiệu ứng mượt mà hơn.
• Biểu tượng ứng dụng mới.
• Chế độ không tiết lộ kết quả: ẩn kết quả cho đến khi bạn muốn xem. Bật “Spoiler-free” trong phần cài đặt của ứng dụng.
• Theo dõi tỉ số trực tiếp trên Màn hình khóa với Hoạt động trực tiếp.
• Hỗ trợ iPhone Duo: xem danh sách và trang đang mở cạnh nhau.
• Ảnh tuyển thủ trong đội hình trận đấu.
• Nhiều sửa lỗi nhỏ về cuộn trang, tìm kiếm và hiệu ứng.

Bạn thích Flank? Một đánh giá trên App Store sẽ giúp những người hâm mộ Valorant khác tìm thấy ứng dụng.""",
        "terms": "Điều khoản dịch vụ",
        "privacy": "Chính sách quyền riêng tư",
    },
    "French": {
        "name": "Flank: Esports en direct",
        "subtitle": "Scores et calendrier Valorant",
        "keywords": "vct,vlr,gg,match,résultats,stats,classement,équipe,joueurs,tournoi,actu,esport,arbre,widget,tracker",
        "promo": "Le VCT 2027 Kickoff commence en janvier. Ajoutez vos équipes favorites pour recevoir un rappel avant "
        "leurs matchs et suivez chaque carte en direct.",
        "description": """Suivez le Valorant professionnel, du premier choix de carte au dernier round. Flank réunit scores en direct, calendrier, résultats, statistiques et arbres du VCT, des Challengers, de Game Changers et bien plus dans une seule app iPhone.

Gratuit, sans publicité, sans compte et sans suivi.

SCORES EN DIRECT ET RÉSULTATS
• Des scores en direct qui se mettent à jour tout seuls
• Choix et bans de cartes, et le score de chaque carte
• Les prochains matchs dans votre fuseau horaire
• Liens vers les streams et les VOD

REVIVEZ CHAQUE ROUND
• Les éliminations round par round, avec la position des joueurs sur la carte
• Comment chaque round a été gagné : élimination, explosion ou désamorçage
• L'économie de chaque équipe

NE MANQUEZ PLUS VOTRE ÉQUIPE
• Des rappels avant les matchs de vos équipes favorites
• Des widgets pour le prochain match et les scores en direct
• Ajout des matchs à votre calendrier
• Favoris synchronisés entre vos appareils avec iCloud

DES STATS DÉTAILLÉES
• Rating, ACS, K/D/A et plus pour chaque joueur sur chaque carte
• Profils des joueurs et des équipes avec historique des matchs
• Taux de victoire des équipes sur chaque carte, en attaque et en défense

ÉVÉNEMENTS, CLASSEMENTS ET ACTUALITÉS
• Arbres de playoffs, classements de groupes et phases
• Classements des équipes : Amériques, EMEA, Pacifique, Chine et plus
• Les dernières actualités de l'esport Valorant

L'app est en anglais. Les données des matchs viennent de VLR.GG.

Une question ou une idée ? Écrivez à patryk@chef.ski.""",
        "whatsNew": """Un tout nouveau Flank.

• Nouveau design : un style plus épuré et plus arrondi sur chaque écran, avec des animations plus fluides.
• Nouvelle icône.
• Mode sans spoiler : les résultats restent masqués jusqu'à ce que vous les demandiez. Activez « Spoiler-free » dans les réglages de l'app.
• Suivez le score en direct sur votre écran verrouillé grâce aux Activités en direct.
• Adapté à l'iPhone Duo : la liste et la page ouverte s'affichent côte à côte.
• Photos des joueurs dans les compositions.
• De nombreuses petites corrections du défilement, de la recherche et des animations.

Vous aimez Flank ? Une note sur l'App Store aide d'autres fans de Valorant à le trouver.""",
        "terms": "Conditions d'utilisation",
        "privacy": "Politique de confidentialité",
    },
    "German": {
        "name": "Flank: Esports-Ergebnisse live",
        "subtitle": "Valorant-Stats & Spielplan",
        "keywords": "vct,vlr,gg,spiele,plan,rangliste,team,spieler,turnier,news,esport,bracket,tracker,widget",
        "promo": "VCT 2027 Kickoff startet im Januar. Füge deine Lieblingsteams hinzu, lass dich vor ihren Spielen "
        "erinnern und verfolge jede Map mit Live-Ergebnissen und Stats.",
        "description": """Verfolge professionelles Valorant vom ersten Map-Pick bis zur letzten Runde. Flank vereint Live-Ergebnisse, Spielplan, Resultate, Statistiken und Turnierbäume von VCT, Challengers, Game Changers und mehr in einer iPhone-App.

Kostenlos, ohne Werbung, ohne Konto und ohne Tracking.

LIVE-ERGEBNISSE UND RESULTATE
• Live-Ergebnisse, die sich von selbst aktualisieren
• Map-Picks, Vetos und der Spielstand jeder Map
• Kommende Spiele in deiner Zeitzone
• Links zu Streams und VODs

JEDE RUNDE IM REPLAY
• Kills Runde für Runde, mit den Positionen der Spieler auf der Map
• Wie jede Runde gewonnen wurde: Eliminierung, Detonation oder Entschärfung
• Die Economy beider Teams

VERPASS DEIN TEAM NICHT
• Erinnerungen, bevor deine Lieblingsteams spielen
• Widgets für das nächste Spiel und Live-Ergebnisse
• Spiele zum Kalender hinzufügen
• Favoriten werden über iCloud zwischen deinen Geräten synchronisiert

DETAILLIERTE STATISTIKEN
• Rating, ACS, K/D/A und mehr für jeden Spieler auf jeder Map
• Spieler- und Teamprofile mit Spielverlauf
• Siegquoten der Teams auf jeder Map, in Angriff und Verteidigung

EVENTS, RANGLISTEN UND NEWS
• Playoff-Bäume, Gruppentabellen und Phasen
• Team-Ranglisten für Amerika, EMEA, Pazifik, China und mehr
• Die neuesten Nachrichten aus dem Valorant-Esport

Die App ist auf Englisch. Die Spieldaten stammen von VLR.GG.

Fragen oder Ideen? Schreib an patryk@chef.ski.""",
        "whatsNew": """Ein ganz neues Flank.

• Neues Design: ein klarerer, runderer Look auf jedem Bildschirm, mit flüssigeren Animationen.
• Neues App-Symbol.
• Spoilerfreier Modus: Ergebnisse bleiben verborgen, bis du sie sehen willst. Aktiviere „Spoiler-free“ in den Einstellungen der App.
• Verfolge den Spielstand mit Live-Aktivitäten direkt auf dem Sperrbildschirm.
• Angepasst an das iPhone Duo: Liste und geöffnete Seite nebeneinander.
• Spielerfotos in den Aufstellungen.
• Viele kleine Korrekturen bei Scrollen, Suche und Animationen.

Gefällt dir Flank? Eine Bewertung im App Store hilft anderen Valorant-Fans, die App zu finden.""",
        "terms": "Nutzungsbedingungen",
        "privacy": "Datenschutzerklärung",
    },
    "Spanish (Mexico)": {
        "name": "Flank: Esports en vivo",
        "subtitle": "Marcador y calendario Valorant",
        "keywords": "vct,vlr,gg,partidos,resultados,stats,ranking,equipos,jugadores,torneo,noticias,esport,llaves,tracker",
        "promo": "El VCT 2027 Kickoff empieza en enero. Agrega tus equipos favoritos para recibir un recordatorio antes de "
        "que jueguen y sigue cada mapa en vivo.",
        "description": """Sigue el Valorant profesional desde la primera elección de mapa hasta la última ronda. Flank reúne marcadores en vivo, calendario, resultados, estadísticas y llaves del VCT, Challengers, Game Changers y más en una sola app para iPhone.

Gratis, sin anuncios, sin cuenta y sin rastreo.

MARCADORES EN VIVO Y RESULTADOS
• Marcadores en vivo que se actualizan solos
• Selección y vetos de mapas, y el marcador de cada mapa
• Próximos partidos en tu zona horaria
• Enlaces a transmisiones y VODs

REVIVE CADA RONDA
• Eliminaciones ronda por ronda, con la posición de los jugadores en el mapa
• Cómo se ganó cada ronda: eliminación, detonación o desactivación
• Economía de cada equipo

NO TE PIERDAS A TU EQUIPO
• Recordatorios antes de que jueguen tus equipos favoritos
• Widgets con el próximo partido y los marcadores en vivo
• Agrega cualquier partido a tu calendario
• Favoritos sincronizados entre tus dispositivos con iCloud

ESTADÍSTICAS A FONDO
• Rating, ACS, K/D/A y más de cada jugador en cada mapa
• Perfiles de jugadores y equipos con historial de partidos
• Porcentaje de victorias de los equipos en cada mapa, en ataque y defensa

EVENTOS, RANKINGS Y NOTICIAS
• Llaves de playoffs, tablas de grupos y fases
• Rankings de equipos de Américas, EMEA, Pacífico, China y más
• Las últimas noticias de los esports de Valorant

La app está en inglés. Los datos de los partidos provienen de VLR.GG.

¿Preguntas o ideas? Escribe a patryk@chef.ski.""",
        "whatsNew": """Un Flank totalmente nuevo.

• Nuevo diseño: un estilo más limpio y redondeado en cada pantalla, con animaciones más fluidas.
• Nuevo ícono de la app.
• Modo sin spoilers: oculta los resultados hasta que quieras verlos. Activa “Spoiler-free” en los ajustes de la app.
• Sigue el marcador en vivo en la pantalla bloqueada con las Actividades en Vivo.
• Adaptado al iPhone Duo: ve la lista y la página abierta lado a lado.
• Fotos de los jugadores en las alineaciones.
• Muchas correcciones pequeñas en el desplazamiento, la búsqueda y las animaciones.

¿Te gusta Flank? Una calificación en el App Store ayuda a otros fans de Valorant a encontrarla.""",
        "terms": "Términos del servicio",
        "privacy": "Política de privacidad",
    },
}


def build():
    result = {}
    for locale, text in LOCALES.items():
        text = dict(text)
        terms, privacy = text.pop("terms"), text.pop("privacy")
        text["description"] += f"\n\n{terms}: {URLS['terms']}\n{privacy}: {URLS['privacy']}\n\n{RIOT}"
        result[locale] = text | {"supportURL": URLS["support"], "privacyURL": URLS["privacy"]}
    return result


def problems(locale, text):
    for field, limit in LIMITS.items():
        if len(text[field]) > limit:
            yield f"{locale}: {field} is {len(text[field])} characters, over {limit}"
    keywords = text["keywords"].split(",")
    if any(k != k.strip() or not k for k in keywords):
        yield f"{locale}: keywords have spaces around a comma or an empty entry"
    if len(set(keywords)) != len(keywords):
        yield f"{locale}: a keyword is repeated"
    shown = set(re.findall(r"\w+", (text["name"] + " " + text["subtitle"]).lower()))
    for word in keywords:
        if word in shown:
            yield f"{locale}: “{word}” is already in the name or subtitle"


if __name__ == "__main__":
    data = build()
    if "--json" in sys.argv:
        print(json.dumps(data, ensure_ascii=False, indent=1))
        sys.exit()
    found = [p for locale, text in data.items() for p in problems(locale, text)]
    for locale, text in data.items():
        print(f"{locale:22}", *(f"{f} {len(text[f])}/{LIMITS[f]}" for f in LIMITS), sep="  ")
    print(*found, sep="\n")
    sys.exit(bool(found))
