/**
 * DramaGenAI 前端 Mock 数据中心（纯长小说解说模式：长章节 -> 5~6 分钟、6~8 幕动态漫解说视频）
 * 后续对接 Spring Boot 后端接口时，可直接将此文件中的结构映射为 DTO / API 响应。
 */

export const MAX_NARRATION_LENGTH = 300;

export const SHOT_STATUS = {
  PENDING: 'PENDING',
  VALIDATION_ERROR: 'VALIDATION_ERROR',
  AUDIO_DONE: 'AUDIO_DONE',
  IMAGE_DONE: 'IMAGE_DONE',
  DONE: 'DONE',
  FAILED: 'FAILED',
};

export const STATUS_META = {
  PENDING: {
    label: 'PENDING',
    zh: '待生成',
    badgeClass: 'bg-slate-100 text-slate-600 border-slate-200',
    dotClass: 'bg-slate-400',
  },
  VALIDATION_ERROR: {
    label: 'VALIDATION_ERROR',
    zh: '待修复',
    badgeClass: 'bg-rose-50 text-rose-700 border-rose-200',
    dotClass: 'bg-rose-500',
  },
  AUDIO_DONE: {
    label: 'AUDIO_DONE',
    zh: '配音完成',
    badgeClass: 'bg-sky-50 text-sky-700 border-sky-200',
    dotClass: 'bg-sky-500',
  },
  IMAGE_DONE: {
    label: 'IMAGE_DONE',
    zh: '画面完成',
    badgeClass: 'bg-violet-50 text-violet-700 border-violet-200',
    dotClass: 'bg-violet-500',
  },
  DONE: {
    label: 'DONE',
    zh: '已完成',
    badgeClass: 'bg-emerald-50 text-emerald-700 border-emerald-200',
    dotClass: 'bg-emerald-500',
  },
  FAILED: {
    label: 'FAILED',
    zh: '执行失败',
    badgeClass: 'bg-amber-50 text-amber-800 border-amber-300',
    dotClass: 'bg-amber-500',
  },
};

export const CAMERA_MOTION_OPTIONS = [
  { value: 'zoom_in', label: 'zoom_in（缓慢推进）', shortLabel: '缓慢推进' },
  { value: 'zoom_out', label: 'zoom_out（镜头拉远）', shortLabel: '镜头拉远' },
  { value: 'pan_left', label: 'pan_left（向左摇镜）', shortLabel: '向左摇镜' },
];

export const INITIAL_PROJECT = {
  id: 'proj_long_2026_ep01',
  title: '《青玉女帝归来》第一集：雨夜退婚，残魂觉醒',
  // 模拟导入的 3200 字长篇小说章节节选（前端预置展示核心段落，并标注模拟章节总字数）
  simulated_chapter_words: 3200,
  novel_text: `第一章  暴雨退婚，古玉微鸣

戌时三刻，青云宗山门外雷声大作，暴雨如注。

青石广场上燃着十二盏避雨灵灯，照得满地积水泛出冷白的光。林晚一身素白弟子服早已被雨水浸透，发丝贴在苍白的颊边，右肩那道被执法堂戒尺抽出的血痕，正顺着袖口缓缓滴落。

高阶之上，身着锦绣金纹道袍的顾长渊负手而立，身旁撑伞的正是宗门新晋圣女苏明月。顾长渊指尖一扬，那张盖着两家灵印的绯红婚书便在灵力震荡下寸寸碎裂，纸屑混着泥水砸在林晚脚边。

“林晚，三年前你测出冰火双灵根，顾家才与你定下婚约。”顾长渊声音冷漠，不带半分旧情，“如今你在寒渊试炼中灵根尽毁，连引气入体都做不到，留在青云宗只会徒增笑柄。今日退婚，逐出山门，从此你我两清。”

廊檐下围观的上百名弟子哄笑四起。有人讥讽她不过是靠婚约攀附顾家的落魄旁支，也有人低声议论，说她身无灵力又得罪了苏圣女，今夜走出青云山脉，多半连妖兽横行的黑松林都活不过去。

林晚没有争辩，也没有去捡地上的碎纸。她只是慢慢攥紧了左手——破损的素白袖口里，那枚自幼佩戴、沾了她肩头鲜血的青色古玉，此刻竟滚烫得如同烧红的烙铁。

下一瞬，一道跨越三百年的清冷神识在她识海轰然炸开：“好一个青云宗，好一个退婚逐门。小丫头，既承我血脉，这副残破灵根，便由本帝替你重铸……”

风声骤停，坠落半空的雨滴仿佛被无形剑意凝固了一瞬。林晚缓缓抬起双眼，漆黑瞳孔深处掠过一抹无人察觉的淡金神辉。三个月后的苍梧秘境大比，欠她的一切，她会亲手十倍讨回。`,
  style_anchor:
    '国风唯美厚涂二次元，电影级丁达尔光效，青灰冷雨与鎏金神辉高对比，9:16 竖屏动态漫构图，细腻发丝、衣袂与雨滴质感',
  character_anchor:
    '女主林晚：黑长直高马尾，眉眼清冷倔强，身着破损素白宗门弟子服，左袖藏一枚发光青色古玉，眼底偶现淡金神辉',
};

/**
 * 6 幕长小说解说分镜（总时长约 5 分 03 秒 / 303.0s，每镜约 46~55 秒，配音台词约 175~215 字）
 */
export const INITIAL_SHOTS = [
  {
    id: 'shot-1',
    shot_index: 1,
    status: SHOT_STATUS.DONE,
    narration_text:
      '故事的开端，是一个雷电交加的暴雨之夜。青云宗的青石广场上，十二盏避雨灵灯把积水照得惨白。曾经的天之骄女林晚，此刻穿着早已被雨水浸透的素白弟子服，右肩还带着执法堂戒尺留下的血痕。站在高阶上的未婚夫顾长渊，连伞都懒得为她撑一把，反手就用灵力将两家的绯红婚书震得粉碎。纸屑混着泥水砸在她脚边，顾长渊居高临下地宣布退婚，并将灵根尽废的她当众逐出山门，彻底斩断了三年的情分。',
    image_prompt:
      '暴雨倾盆的青云宗青石广场，十二盏冷白灵灯映照水洼，撕碎的绯红婚书在雨幕中飘落，白衣染血的少女林晚孤身立于阶下，高阶上金纹道袍男子冷漠俯视，电影级国风厚涂构图',
    camera_motion: 'zoom_in',
    audio_duration_ms: 49000,
    is_reused: false,
    render_version: 1,
    scene_theme: 'rain_tearing',
    artifacts: {
      audio_file: 'shot_1_tts.mp3',
      image_file: 'shot_1_frame.png',
      video_file: 'shot_1.mp4',
    },
  },
  {
    id: 'shot-2',
    shot_index: 2,
    status: SHOT_STATUS.DONE,
    narration_text:
      '面对突如其来的羞辱，廊檐下围观的上百名宗门弟子非但没有一人同情，反而爆发出刺耳的哄笑声。所有人都知道，林晚三个月前在寒渊试炼中灵根破碎，如今连最基础的引气入体都做不到。一旁撑伞的新晋圣女苏明月嘴角噙着若有若无的冷笑，人群里更是有人小声嘀咕，说她如今身无灵力又得罪了大人物，今晚只要踏出青云山脉一步，恐怕连黑松林里的低阶妖兽都应付不了，注定要悄无声息地死在荒野之中。',
    image_prompt:
      '朱红宫檐下撑着油纸伞的宗门众人神色轻蔑哄笑，华服女配立于人群前方嘴角含笑，虚化前景是密集雨帘，冷暖光线强烈反差，横移中景群像构图',
    camera_motion: 'pan_left',
    audio_duration_ms: 46500,
    is_reused: false,
    render_version: 1,
    scene_theme: 'crowd_gaze',
    artifacts: {
      audio_file: 'shot_2_tts.mp3',
      image_file: 'shot_2_frame.png',
      video_file: 'shot_2.mp4',
    },
  },
  {
    id: 'shot-3',
    shot_index: 3,
    status: SHOT_STATUS.DONE,
    narration_text:
      '可高高在上的众人根本不知道，林晚既没有哭闹求饶，也没有低头去捡地上的碎纸，并不是因为她已经认命。就在肩头鲜血顺着衣袖滑落掌心的那一刻，她左袖里那枚从小贴身佩戴的青色古玉，突然变得滚烫如烙铁。紧接着，一道跨越了三百年的清冷威压在她识海深处轰然炸开。原来这枚看似普通的残玉里，封印着三百年后曾证道飞升的女帝残魂。沾染同源血脉的这一刻，沉睡已久的女帝终于彻底苏醒了。',
    image_prompt:
      '特写林晚紧握的左手与破损白袖，一枚沾血青色古玉骤然爆发璀璨金色符文流光，雨滴在气浪震荡下悬停半空，背景隐约浮现威严女帝光影轮廓，电影级微距光效',
    camera_motion: 'zoom_in',
    audio_duration_ms: 53000,
    is_reused: false,
    render_version: 1,
    scene_theme: 'jade_awakening',
    artifacts: {
      audio_file: 'shot_3_tts.mp3',
      image_file: 'shot_3_frame.png',
      video_file: 'shot_3.mp4',
    },
  },
  {
    id: 'shot-4',
    shot_index: 4,
    status: SHOT_STATUS.DONE,
    narration_text:
      '离开青云山门后，林晚独自躲进黑松林深处的废弃石窟。女帝残魂并未夺舍她的躯壳，而是传授给她一部失传已久的太初剑经，并耗尽残存神源，帮她一点点剥离体内的暗伤与废脉。那一夜，石窟外狂风呼啸，石窟内金光如潮水般涌入她的经脉。剧烈的重塑之痛让林晚咬破嘴唇，但她始终没有退缩半步。直到黎明破晓，原本碎裂不堪的冰火灵根彻底涅槃，化作万中无一的混沌剑骨，她的修为也在一夜之间连破三重境。',
    image_prompt:
      '幽暗古石窟内，盘膝打坐的林晚周身被金色剑气与青色灵光环绕，无数符文环绕经脉流转，洞口透入一缕破晓晨光，神秘宏大的修行突破场景，国风唯美厚涂',
    camera_motion: 'zoom_out',
    audio_duration_ms: 55000,
    is_reused: false,
    render_version: 1,
    scene_theme: 'spirit_forge',
    artifacts: {
      audio_file: 'shot_4_tts.mp3',
      image_file: 'shot_4_frame.png',
      video_file: 'shot_4.mp4',
    },
  },
  {
    id: 'shot-5',
    shot_index: 5,
    status: SHOT_STATUS.DONE,
    narration_text:
      '转眼三个月过去，十年一度的苍梧秘境大比正式开启，各大宗门的精英齐聚云巅演武场。顾长渊与苏明月风光无限地率领青云宗弟子入场，所有人都默认这次魁首非他们莫属。就在大比钟声即将敲响之际，一道身披青衫、腰悬铁剑的纤细身影踏着晨雾缓缓走上石阶。人群瞬间陷入死寂，顾长渊瞳孔骤缩，怎么也不敢相信，那个本该葬身黑松林的弃徒，竟然以散修第一的身份堂堂正正地站在了自己面前。',
    image_prompt:
      '云海缭绕的宏伟演武场石阶之上，一袭利落青白剑袍的林晚负剑拾级而上，晨雾在她身后散开，对面高台上的旧敌震惊失色，远景大气构图，丁达尔晨光',
    camera_motion: 'pan_left',
    audio_duration_ms: 48000,
    is_reused: false,
    render_version: 1,
    scene_theme: 'secret_realm',
    artifacts: {
      audio_file: 'shot_5_tts.mp3',
      image_file: 'shot_5_frame.png',
      video_file: 'shot_5.mp4',
    },
  },
  {
    id: 'shot-6',
    shot_index: 6,
    status: SHOT_STATUS.DONE,
    narration_text:
      '擂台钟鸣落定，顾长渊恼羞成怒，抢先祭出青云宗镇派剑阵，想要当众将林晚彻底镇压，挽回颜面。漫天剑影倾泻而下，观战席上惊呼一片。然而林晚神色平静如水，只轻轻抬手握住腰间那柄看似平凡的铁剑。下一刹，淡金色的女帝剑意冲霄而起，仅仅一剑横斩，便将号称不可撼动的护宗剑阵硬生生劈成两半。漫天碎光之中，林晚抬眼冷笑，声音清晰地传遍全场：今日这一剑只是开始，你们欠我的，来日必将十倍奉还。',
    image_prompt:
      '演武擂台中央，林晚拔剑横斩爆发耀眼鎏金剑气，漫天蓝色剑阵光幕应声碎裂化作星火，少女黑发飞扬瞳孔泛金，仰拍英雄视角，镜头缓慢拉远极具史诗压迫感',
    camera_motion: 'zoom_out',
    audio_duration_ms: 51500,
    is_reused: false,
    render_version: 1,
    scene_theme: 'empress_vow',
    artifacts: {
      audio_file: 'shot_6_tts.mp3',
      image_file: 'shot_6_frame.png',
      video_file: 'shot_6.mp4',
    },
  },
];

/**
 * 演示“模拟校验报错”时注入的异常数据
 * 第 2 镜台词超过 300 字上限，第 4 镜画面描述置空
 */
export const MOCK_VALIDATION_ERROR_PATCH = {
  2: {
    narration_text:
      '面对突如其来的羞辱，廊檐下围观的上百名宗门弟子非但没有一人站出来为林晚说句公道话，反而齐刷刷爆发出刺耳无比的哄笑声，笑声在暴雨中的广场上久久回荡，显得格外冷酷无情。所有人都清楚地记得，林晚三个月前在寒渊试炼中遭遇暗算导致灵根彻底破碎，如今连最基础的引气入体都根本无法完成，早已被长老们彻底放弃。一旁撑着油纸伞的新晋圣女苏明月嘴角噙着若有若无的得意冷笑，眼神里满是胜利者的傲慢与不屑，周围巴结她的内门弟子们更是纷纷附和，小声议论说林晚如今既没有灵力护体又彻底得罪了宗门高层的核心人物，今夜只要踏出青云山脉一步，别说寻找什么东山再起的机缘，恐怕连黑松林边缘那些最低阶的嗜血妖兽都根本应付不了，注定要悄无声息地惨死在荒郊野外，永远不会再有任何翻身的可能。',
  },
  4: {
    image_prompt: '',
  },
};

/**
 * 定向修复（Repair）时的 Mock LLM 修复结果映射
 */
export const MOCK_REPAIR_PRESETS = {
  1: {
    narration_text: INITIAL_SHOTS[0].narration_text,
    image_prompt: INITIAL_SHOTS[0].image_prompt,
  },
  2: {
    narration_text: INITIAL_SHOTS[1].narration_text,
    image_prompt: INITIAL_SHOTS[1].image_prompt,
  },
  3: {
    narration_text: INITIAL_SHOTS[2].narration_text,
    image_prompt: INITIAL_SHOTS[2].image_prompt,
  },
  4: {
    narration_text: INITIAL_SHOTS[3].narration_text,
    image_prompt: INITIAL_SHOTS[3].image_prompt,
  },
  5: {
    narration_text: INITIAL_SHOTS[4].narration_text,
    image_prompt: INITIAL_SHOTS[4].image_prompt,
  },
  6: {
    narration_text: INITIAL_SHOTS[5].narration_text,
    image_prompt: INITIAL_SHOTS[5].image_prompt,
  },
};

/**
 * 初始 gen_task_log 任务与成本账本 Mock 数据
 */
export const INITIAL_TASK_LOGS = [
  {
    id: 'log-1001',
    timestamp: '10:12:04',
    shot_label: '全局',
    step: 'LLM',
    duration_ms: 2140,
    is_reused: false,
    status: 'SUCCESS',
    message: '提炼 3200 字小说核心剧情，生成 6 幕长解说分镜脚本',
  },
  {
    id: 'log-1002',
    timestamp: '10:12:08',
    shot_label: 'Shot #1',
    step: 'TTS',
    duration_ms: 1480,
    is_reused: false,
    status: 'SUCCESS',
    message: '合成长解说配音，实测时长 49.0s，自动切分 12 条短字幕',
  },
  {
    id: 'log-1003',
    timestamp: '10:12:12',
    shot_label: 'Shot #2',
    step: 'IMAGE',
    duration_ms: 42,
    is_reused: true,
    status: 'SUCCESS',
    message: '命中关键帧缓存，直接复用第 2 幕画面',
  },
  {
    id: 'log-1004',
    timestamp: '10:12:16',
    shot_label: 'Shot #4',
    step: 'IMAGE',
    duration_ms: 2890,
    is_reused: false,
    status: 'SUCCESS',
    message: '结合画风与主角外貌设定，生成第 4 幕高清关键帧',
  },
  {
    id: 'log-1005',
    timestamp: '10:12:20',
    shot_label: 'Shot #6',
    step: 'FFMPEG',
    duration_ms: 1320,
    is_reused: false,
    status: 'SUCCESS',
    message: '按 51.5s 真实音频与短字幕时间轴合成单幕视频',
  },
  {
    id: 'log-1006',
    timestamp: '10:12:23',
    shot_label: '全局',
    step: 'FFMPEG',
    duration_ms: 1180,
    is_reused: false,
    status: 'SUCCESS',
    message: '无损拼接 6 幕时间轴（总时长 5分03秒），成片预览就绪',
  },
];
