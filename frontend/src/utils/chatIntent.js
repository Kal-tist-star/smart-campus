// 规则咨询与取消意图优先于快捷办理，含糊的动作留给学生确认。
export function chatIntent(text) {
  // 公共制度题白名单：这类问题必须走 information（后端才有云端/知识库通道）
  const PUBLIC_QUESTIONS = [
    '期末成绩什么时候出', '每学期选课学分上限是多少', '退课需要什么条件',
    '满员课程如何申请补选', '绩点如何计算', '请假审批流程是什么'
  ]
  const normalized = String(text || '').trim().replace(/[？?！!。.\s]+$/, '')
  if (PUBLIC_QUESTIONS.includes(normalized)) return 'information'
  // 纯咨询 / 叫停：无论如何不触发办事
  if (/先别|先不|暂不|暂时不|别帮我|仅咨询|只是问|只想了解/.test(text)) return 'information'
  // 「不要|不想」只有在不含动作词时才算咨询，否则是明确的办理请求
  if (/不要|不想/.test(text) && !/帮我|我要|我想|退掉|退了|申请|办理|提交/.test(text)) return 'information'
  if (/退/.test(text) && /如果|假如|预览|哪门|哪些|会怎样|会怎么样|能不能退|能退吗|还剩|退后|有何影响|什么影响/.test(text)) return 'compare'
  // 制度类提问（不含本人数据指代）→ information：后端据此决定走云端还是本地。
  // 与后端 AiChatService 的 PERSONAL_HINT/POLICY_HINT 保持同一口径，改一处要同步另一处。
  const personal = /我的|本人|帮我|给我|替我|我(?:要|想|在)?(?:选|退|补|请|申|查|报|改)|我(?:的)?(?:成绩|绩点|课表|课程|学分|申请|审批|请假|学号|姓名|班级|专业|宿舍|奖学金|考试安排)/
  const policy = /制度|规定|办法|细则|条例|政策|流程|规则|要求|条件|标准|学分|绩点|GPA|退课|选课|补选|免修|重修|请假|审批|毕业|学位|论文|答辩|考试|成绩|公告|通知|奖学金|评优|处分|学籍|休学|复学|转专业|学期|课程|什么时候|多久|多少|怎么|如何|为什么/
  if (!personal.test(text) && policy.test(text)) return 'information'
  if (/规定|规则|条件|政策|要求|流程|上限|了解|需要什么|是什么|对应|换算|谁批|多久|会怎样|会怎么样|有什么影响/.test(text)) return 'information'
  if (/申请.{0,4}(到哪|进度|状态)|我的申请|查.{0,4}审批/.test(text)) return 'tools'
  if (/能不能|是否|可不可以|能.{0,2}退|可以退|可以请/.test(text)) return 'eligibility'
  const drop = /退课|退掉|取消选课|退了/.test(text)
  const leave = /请假|病假|请.{0,6}天假/.test(text)
  if (drop || leave) {
    if (!/帮我|我要|我想|我.{0,5}想请|申请|办理|提交|退掉|我要把/.test(text)) return 'clarify'
    return drop ? 'drop' : 'leave'
  }
  if (/推荐|建议/.test(text)) return 'tools'
  if (/选课|补选|想选|帮我选|我要选|还有什么.{0,4}课|哪些课.{0,3}可选/.test(text)) return 'select'
  if (/课程|我的课|已选|我选了|申请|审批|成绩|绩点|GPA|学分|名额|课表|公告/.test(text)) return 'tools'
  return 'information'
}
