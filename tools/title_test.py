#!/usr/bin/env python3
"""Does the patch find the right archived file for a title, and never a wrong one? In any language.

title_test.py patched.apk --r8 r8.jar --android android.jar [--java-home JDK] [--serial ID]

Runs the code of a patched BitChord, the app's own search and choice included, on a connected Android
phone. Installs nothing and needs no root. Every line of the result has to say ok.
"""
import collections
import itertools
import unicodedata

from phone import Phone

# Title in its own script, romanized or simplified, in English, the artist in both scripts, seconds
SONGS = [line.split("|") for line in """\
夜に駆ける|Yoru ni Kakeru|Racing into the Night|YOASOBI|YOASOBI|258
怪物|Kaibutsu|Monster|YOASOBI|YOASOBI|206
群青|Gunjou|Blue|YOASOBI|YOASOBI|248
三原色|Sangenshoku|RGB|YOASOBI|YOASOBI|222
祝福|Shukufuku|The Blessing|YOASOBI|YOASOBI|196
アイドル|Aidoru|Idol|YOASOBI|YOASOBI|213
たぶん|Tabun|Haven't|YOASOBI|YOASOBI|256
勇者|Yuusha|The Brave|YOASOBI|YOASOBI|193
もう少しだけ|Mou Sukoshi Dake|Just a Little Step|YOASOBI|YOASOBI|220
踊り子|Odoriko|Dancer|Vaundy|Vaundy|236
花占い|Hanauranai|Flower Fortune|Vaundy|Vaundy|230
怪獣の花唄|Kaiju no Hanauta|Monster's Flower Song|Vaundy|Vaundy|224
恋風邪にのせて|Koikaze ni Nosete|Riding on a Cold|Vaundy|Vaundy|208
死ぬのがいいわ|Shinunoga E-Wa|I'd Rather Die|藤井 風|Fujii Kaze|185
きらり|Kirari|Sparkle|藤井 風|Fujii Kaze|231
まつり|Matsuri|Festival|藤井 風|Fujii Kaze|229
帰ろう|Kaerou|Let's Go Home|藤井 風|Fujii Kaze|290
花|Hana|Flower|藤井 風|Fujii Kaze|206
満ちてゆく|Michi Teyu Ku|Overflowing|藤井 風|Fujii Kaze|312
何なんw|Nan-Nan|What the Heck|藤井 風|Fujii Kaze|322
感電|Kanden|Electrified|米津玄師|Kenshi Yonezu|265
馬と鹿|Uma to Shika|Horse and Deer|米津玄師|Kenshi Yonezu|225
海の幽霊|Umi no Yuurei|Spirits of the Sea|米津玄師|Kenshi Yonezu|237
打上花火|Uchiagehanabi|Fireworks|DAOKO × 米津玄師|DAOKO, Kenshi Yonezu|289
月を見ていた|Tsuki Wo Miteita|Moongazing|米津玄師|Kenshi Yonezu|276
うっせぇわ|Usseewa|Shut Up|Ado|Ado|204
踊|Odo|Dance|Ado|Ado|212
新時代|Shinjidai|New Genesis|Ado|Ado|227
だから僕は音楽を辞めた|Dakara Boku wa Ongaku wo Yameta|That's Why I Gave Up on Music|ヨルシカ|Yorushika|245
ただ君に晴れ|Tada Kimi ni Hare|Cloudless|ヨルシカ|Yorushika|200
春泥棒|Haru Dorobou|Spring Thief|ヨルシカ|Yorushika|291
残響散歌|Zankyosanka|Reverberation|Aimer|Aimer|185
紅蓮華|Gurenge|Crimson Lotus|LiSA|LiSA|238
炎|Homura|Flame|LiSA|LiSA|275
前前前世|Zenzenzense|Past Past Past Life|RADWIMPS|RADWIMPS|285
千本桜|Senbonzakura|A Thousand Cherry Trees|黒うさP feat. 初音ミク|Kurousa-P feat. Hatsune Miku|244
シャルル|Sharuru|Charles|バルーン|balloon|232
ロキ|Roki|Loki|みきとP|mikitoP|227
マリーゴールド|Mariigoorudo|Marigold|あいみょん|Aimyon|307
裸の心|Hadaka no Kokoro|Naked Heart|あいみょん|Aimyon|294
丸ノ内サディスティック|Marunouchi Sadistic|Marunouchi Sadist|椎名林檎|Sheena Ringo|234
ハナミズキ|Hanamizuki|Dogwood|一青窈|Yo Hitoto|343
津軽海峡・冬景色|Tsugaru Kaikyo Fuyugeshiki|Tsugaru Strait Winter View|石川さゆり|Sayuri Ishikawa|228
KICK BACK|KICK BACK|KICK BACK|米津玄師|Kenshi Yonezu|193
ビビデバ|Bibbidiba|Bibbidi Ba|星街すいせい|Suisei Hoshimachi|171
燃えよ|Mo-Eh-Yo|Ignite|藤井 風|Fujii Kaze|300
もうええわ|Mo-Eh-Wa|Enough|藤井 風|Fujii Kaze|248
残酷な天使のテーゼ|Zankoku na Tenshi no Thesis|A Cruel Angel's Thesis|高橋洋子|Yoko Takahashi|245
愛♡スクリ～ム！|Ai Sukuriimu!|I Scream!|AiScReam|AiScReam|233
ヴァンパイア|Vampaia|The Vampire|DECO*27|DECO*27|179
強風オールバック|Kyoufuu Ooru Bakku|Strong Wind All Back|Yukopi|ゆこぴ|154
さよーならまたいつか！|Sayonara Mata Itsuka!|Goodbye, See You Again|米津玄師|Kenshi Yonezu|205
ゴーゴー幽霊船|Goo Goo Yuureisen|Go Go Ghost Ship|米津玄師|Kenshi Yonezu|237
晩餐歌|Bansanka|Supper Song|tuki.|tuki.|229
唱|Shou|Show|Ado|Ado|189
Bling-Bang-Bang-Born|BBBB|BlingBangBangBorn|Creepy Nuts|Creepy Nuts|168
なんでもないや|Nandemonaiya|It's Nothing|RADWIMPS|RADWIMPS|344
海のまにまに|Umi no Manimani|At the Mercy of the Sea|YOASOBI|YOASOBI|223
ゆめうつつ|Yume Utsutsu|Daydream|米津玄師|Kenshi Yonezu|237
毎日|Mainichi|Every Day|米津玄師|Kenshi Yonezu|182
全ての人の魂の詩|Subete no Hito no Tamashii no Uta|Poem for Everyone's Souls|ATLUS Sound Team|アトラスサウンドチーム|199
L-O-V-E|LOVE|Love|Nat King Cole|ナット・キング・コール|153
Don't Stop Believin'|Dont Stop Believin|Don’t Stop Believing|Journey|ジャーニー|250""".split("\n")]

SONGS += [line.split("|") for line in """\
山丘|Shan Qiu|Hill|李宗盛|Jonathan Lee|405
青花瓷|Qing Hua Ci|Blue and White Porcelain|周杰倫|Jay Chou|239
七里香|Qi Li Xiang|Common Jasmine Orange|周杰倫|Jay Chou|297
晴天|Qing Tian|Sunny Day|周杰倫|Jay Chou|269
告白氣球|告白气球|Love Confession|周杰倫|周杰伦|215
愛人錯過|爱人错过|Somewhere in Time|告五人|Accusefive|292
夜空中最亮的星|Ye Kong Zhong Zui Liang De Xing|The Brightest Star in the Night Sky|逃跑計劃|Escape Plan|252
喜歡你|喜欢你|Like You|Beyond|Beyond|330
月亮代表我的心|Yue Liang Dai Biao Wo De Xin|The Moon Represents My Heart|鄧麗君|Teresa Teng|208
서른 즈음에|Seoreun Jeueume|Around Thirty|김광석|Kim Kwang Seok|288
봄날|Bomnal|Spring Day|방탄소년단|BTS|274
괜찮아|Gwaenchana|It's Okay|비투비|BTOB|207
사건의 지평선|Sageonui Jipyeongseon|Event Horizon|윤하|YOUNHA|300
벚꽃 엔딩|Beotkkot Ending|Cherry Blossom Ending|버스커 버스커|Busker Busker|260
밤편지|Bam Pyeonji|Through the Night|아이유|IU|253
Группа крови|Gruppa Krovi|Blood Type|Кино|Kino|285
Первый раз|Pervyy Raz|First Time|Yanix|Yanix|144
Нас не догонят|Nas Ne Dogonyat|Not Gonna Get Us|Тату|t.A.T.u.|262
Ещё одна осень|Yeshcho Odna Osen|One More Autumn|Группа|Gruppa|240
ناري|Nary|My Fire|عمرو دياب|Amr Diab|287
حبيبي يا نور العين|Habibi Ya Nour El Ain|My Darling, Light of My Eye|عمرو دياب|Amr Diab|301
तुम ही हो|Tum Hi Ho|Only You|अरिजीत सिंह|Arijit Singh|262
बिन तेरे|Bin Tere|Without You|विशाल-शेखर|Vishal-Shekhar|330
दिल से रे|Dil Se Re|From the Heart|ए. आर. रहमान|A. R. Rahman|404
ਲੌਂਗ ਲਾਚੀ|Laung Laachi|Clove and Cardamom|ਮੰਨਤ ਨੂਰ|Mannat Noor|212
ঝড় বাদলে|Jhor Badoley|In Storm and Rain|সৌম্য|Soumya|238
அன்பே வா|Anbe Vaa|Come, My Love|தமிழ்|Tamil|250
അംശം|Amsham|Fraction|അക്സോ|Aksomaniac|281
ลาลาลอย|La La Loy|100 Percent|THE TOYS|THE TOYS|209
ที่เดิม|Tee Derm|The Same Place|โปเตโต้|Potato|255
ອ້າຍຮັກ|Ai Hak|I Love You|Sophana|Sophana|278
תודה|Toda|Thank You|עוזי חיטמן|Uzi Hitman|230
Ζορμπάς|Zorbas|Zorba's Dance|Μίκης Θεοδωράκης|Mikis Theodorakis|260
Lá Thư Cuối Cùng|La Thu Cuoi Cung|The Last Letter|Lam Trường|Lam Truong|291
Người Thứ Ba|Nguoi Thu Ba|The Third Person|Lam Trường|Lam Truong|367
Où va le monde|Ou Va Le Monde|Where Is the World Going|La Femme|La Femme|337
Dernière danse|Derniere Danse|Last Dance|Indila|Indila|213
Ausländer|Auslander|Foreigner|Rammstein|Rammstein|232
Weißes Fleisch|Weisses Fleisch|White Flesh|Rammstein|Rammstein|215
Dziwny jest ten świat|Dziwny Jest Ten Swiat|Strange Is This World|Czesław Niemen|Czeslaw Niemen|217
Dýrð í Dauðaþögn|Dyrd i Daudathogn|Glory in Deathly Silence|Ásgeir|Asgeir|235
Dönence|Donence|The Tropic|Barış Manço|Baris Manco|404
Işıklar|Isiklar|The Lights|Altın Gün|Altin Gun|240
Perdón|Perdon|Sorry|Camila|Camila|264""".split("\n")]

# Songs with nearly the same title by other artists: title, artist, seconds
NAMESAKES = [line.split("|") for line in """\
Bin Tere|Vishal-Shekhar, Shafqat Amanat Ali & Sunidhi Chauhan|330
Bin Tere|Aditya Rikhari|206
Bin Tere (feat. Encore ABJ & Bhaskar)|Seedhe Maut, Hurricane & DL91 Era|227
Bin Tere Sanam|DJ Suketu|225
Tere Bin|Atif Aslam|275
Tere Bina|Arijit Singh & Jonita Gandhi|223
tere bina|Zaeden|157
Renai Circulation|MONOGATARI Series|255
RENAI CIRCULATION - from CrosSing|Rimy|253
Dynamite|BTS|199
Dynamite|Taio Cruz|200""".split("\n")]

# Kana that can be read as romaji
KANA = [line.split() for line in """\
コイコガレ Koikogare
たぶん Tabun
きらり Kirari
まつり Matsuri
ロキ Roki
さくら Sakura
ひまわり Himawari
カナリヤ Kanariya
ツバメ Tsubame
ハナビ Hanabi
キャラバン Kyaraban
チョコ Choko
ジャンヌ Jannu
ざっし Zasshi
マッチ Matchi
ふわふわ Fuwafuwa
りゅうせい Ryuusei
とうきょう Toukyou
ハナミズキ Hanamizuki
シャルル Sharuru
ファンファーレ Fanfaare""".split("\n")]

# A soundtrack in which many pieces are called almost the same: title, seconds
SOUNDTRACK = [line.split("|") for line in """\
全ての人の魂の詩 (P3R ver.)|170
Aria of the Soul (P3R Version)|170
全ての人の魂の戦い (P3R ver.)|349
この不思議な感覚 (P3R ver.)|139
学園の記憶 (P3R ver.)|140
街の記憶 (P3R ver.)|182
試験中… (P3R ver.)|120
避けられぬ戦い (P3R ver.)|174
暗闇より出でしもの (P3R ver.)|114
嫌な予感 (P3R ver.)|62
絆 (P3R ver.)|73
決意 (P3R ver.)|87
深層心理 -Reload-|221
やすらぎ -Reload-|99
Peace -Reload-|99
巌戸台分寮 -Reload-|150
時価ネットたなか -Reload-|91
Living With Determination (P3R ver.)|213
Living With Determination -巌戸台分寮アレンジ- (P3R ver.)|174
Mass Destruction -Reload-|185
Mass Destruction -P3fes Reload-|188
Mass Destruction|187
P3 Fes|89
P3 Fes -Reload-|88
Deep Breath Deep Breath -Reload-|175
Deep Breath Deep Breath -Reincarnation Reload-|311
Full Moon Full Life|293
Full Moon Full Life -Opening Movie Version-|102
Memories of You -Reload-|399
Burn My Dread -Reload-|280
Burn My Dread -Last Battle Reload-|163
Memories from 10 Years Ago -Confrontation-|71
Memories from 10 Years Ago -Recollection-|101
Confrontation|60
tartarus_0d01 (P3R ver.)|78
tartarus_0d02 (P3R ver.)|69
tartarus_0d03 (P3R ver.)|101
tartarus_0d04 (P3R ver.)|133
tartarus_0d05 (P3R ver.)|132
tartarus_0d06 (P3R ver.)|133
Beneath the Mask|277
Beneath the Mask -Rain-|278
Escape|53
Nyx (P3R ver.)|131
Joy (P3R ver.)|178""".split("\n")]

BRACKETS = ["()", "（）", "[]", "［］", "【】", "「」", "『』", "〈〉", "《》"]
DASHES = [" - ", " – ", " — ", " | ", " 〜 "]
HALF_KANA = {}
for code in range(0xFF61, 0xFFA0):
    HALF_KANA.setdefault(unicodedata.normalize("NFKC", chr(code)), chr(code))

cases = []


def add(group, expected, *fields):
    cases.append((group, expected, "\t".join(map(str, fields))))


def half_width(text):
    marks = {"\u3099": "ﾞ", "\u309a": "ﾟ"}
    return "".join(
        "".join(marks.get(c) or HALF_KANA.get(c, c) for c in unicodedata.normalize("NFD", letter)) if "ァ" <= letter <= "ー" else letter
        for letter in text)


def full_width(text):
    return "".join(chr(ord(c) + 0xFEE0) if "!" <= c <= "~" else c for c in text)


def one_song():
    for title, romaji, english, artist, artist_en, seconds in SONGS:
        seconds = int(seconds)
        for written in (title, unicodedata.normalize("NFD", title), half_width(title), full_width(title), title + " (Remastered 2020)"):
            for a, b in ((title, written), (written, title)):
                add("one title, written differently", True, "A", a, b, seconds, seconds + 2)
                add("fast start: one title, written differently", True, "S", a, b)
        if title == romaji:
            continue
        mixed = any("a" <= c <= "z" or "A" <= c <= "Z" for c in unicodedata.normalize("NFKC", title))
        for other in (romaji, english):
            for both in [f"{title} {b[0]}{other}{b[1]}" for b in BRACKETS] + [title + d + other for d in DASHES]:
                for half in (title, other):
                    add("fast start: a title in two languages", True, "S", both, half)
                    if not mixed and any("a" <= c <= "z" for c in other.lower()):
                        add("a title in two languages", True, "A", both, half, seconds, seconds)
        for wanted in (title, f"{title} - {romaji}", f"{title} ({english})", f"{title}（{romaji}）", romaji, english, title + " (TV Size)"):
            for file, a, b in itertools.product((title, romaji, english), (artist, artist_en), (artist, artist_en, "Someone Else")):
                add("linked by the archiver", True, "F", wanted, a, seconds, file, b, seconds + 1, wanted, a, seconds)
        # BitChord searches for "ewa" if a title says "E-Wa", and drops the vowel signs of Hindi or Thai
        if "-" not in title and not any(unicodedata.category(c)[0] == "M" for c in unicodedata.normalize("NFC", title)):
            add("same title, not linked", True, "F", title, artist, seconds, title, artist, seconds + 1)
            add("no artist in the file, not linked", True, "F", title, artist, seconds, title, "Tidal", seconds + 1)
            if artist_en.isascii():  # names in two scripts can't be compared
                add("a cover of the same length", False, "F", title, artist_en, seconds, title, "Another Band", seconds + 1)
        add("only the TV size is archived", False, "F", title, artist, seconds, title, artist, 89)
    for kana, romaji in KANA:
        add("kana against romaji", True, "A", kana, romaji, 200, 200)
        add("fast start: kana against romaji", True, "S", kana, romaji)


def other_songs():
    for a, b in itertools.permutations(SONGS, 2):
        pairs = [(a[0], b[0]), (a[1], b[1]), (f"{a[0]} - {a[1]}", f"{b[0]} - {b[1]}"), (a[0], b[1])]
        for wanted, file in pairs:
            if wanted == file:
                continue
            add("fast start: another song", False, "S", wanted, file)
            add("another song of the same length", False, "F", wanted, "Artist", 200, file, "Artist", 200)
        add("another song's link", False, "F", a[0], "Artist", 200, b[1], "Artist", 200, b[0], "Artist", 200)
    for (a, x), (b, y) in itertools.permutations(SOUNDTRACK, 2):
        add("soundtrack: another piece", False, "F", a, "Artist", x, b, "Artist", y)
        add("soundtrack: another piece's link", False, "F", a, "Artist", x, b, "Artist", y, b, "Artist", y)
    for a, x in SOUNDTRACK:
        add("soundtrack: the piece itself", True, "F", a, "Artist", x, a, "Artist", x)
        add("soundtrack: linked, wrong artist in the file", True, "F", a, "Artist", x, a, "Someone Else", x, a, "Artist", x)


def namesakes():
    for a, b in itertools.product(NAMESAKES, repeat=2):
        add("namesakes: the song itself" if a == b else "namesakes: by another artist", a == b, "F", *a, *b)


def main():
    phone = Phone(__doc__)
    one_song()
    other_songs()
    namesakes()
    answers = dict(
        line.split("\t", 1)
        for line in phone.run("TitleTest", "\n".join(c[2] for c in cases) + "\n").splitlines()
        if "\t" in line)
    groups, wrong = collections.OrderedDict(), []
    for i, (group, expected, fields) in enumerate(cases):
        ok = answers.get(str(i)) == str(expected).lower()
        groups.setdefault(group, []).append(ok)
        if not ok:
            wrong.append(f"  {group}: {fields.replace(chr(9), ' | ')}: {answers.get(str(i), 'no answer')}")
    for group, oks in groups.items():
        print(f"{group:46}{len(oks):7} cases  {'ok' if all(oks) else f'{oks.count(False)} WRONG'}")
    print(*wrong[:40], sep="\n")
    print(f"{len(cases)} cases, {len(wrong)} wrong")
    raise SystemExit(1 if wrong else 0)


main()
