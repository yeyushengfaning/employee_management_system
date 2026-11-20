<template>
  <div>
    <el-card shadow="never">
      <div style="display:flex;gap:8px">
        <el-input
            v-model="question"
            type="textarea"
            :rows="2"
            placeholder="用中文描述你要查什么，例如：查一下教研部所有薪资超过 9000 的讲师"
        />
        <el-button type="primary" :loading="loading" @click="ask" style="height:auto">
          {{ loading ? '生成中…' : '查询' }}
        </el-button>
      </div>
    </el-card>

    <el-alert
        v-if="error"
        :title="error"
        type="error"
        show-icon
        :closable="false"
        style="margin-top:12px"
    />

    <el-card v-if="answer" shadow="never" style="margin-top:12px">
      <div style="font-size:12px;color:#909399;margin-bottom:4px">生成的 SQL</div>
      <pre style="margin:0 0 12px;padding:10px;background:#f5f7fa;border-radius:4px;font-size:12px;white-space:pre-wrap;word-break:break-all">{{ answer.sql }}</pre>

      <el-alert
          v-if="answer.note"
          :title="answer.note"
          type="warning"
          show-icon
          :closable="false"
          style="margin-bottom:12px"
      />

      <el-table :data="answer.rows" border stripe max-height="460">
        <el-table-column
            v-for="col in answer.columns"
            :key="col"
            :prop="col"
            :label="labelMap[col] || col"
            :formatter="cellText"
            min-width="120"
        />
      </el-table>

      <div style="margin-top:8px;font-size:12px;color:#909399">
        共 {{ answer.rowCount }} 条
      </div>
    </el-card>
  </div>
</template>

<script setup>
import { ref } from 'vue'
import { askAgent } from '../api/agent'
import { ElMessage } from 'element-plus'

const question = ref('')
const loading = ref(false)
const answer = ref(null)
const error = ref('')

const jobMap = { 1: '班主任', 2: '讲师', 3: '学工主管', 4: '教研主管', 5: '咨询师' }
const labelMap = {
  id: 'ID', name: '姓名', gender: '性别', job: '职位', salary: '薪资',
  phone: '手机号', entry_date: '入职日期',
  dept_id: '部门ID', dept_name: '部门', create_time: '创建时间',
  total: '数量', avg_salary: '平均薪资'
}

function cellText(row, column, value) {
  if (value === null || value === undefined || value === '') return '-'
  if (column.property === 'job') return jobMap[value] ?? value
  return value
}

async function ask() {
  if (!question.value.trim()) {
    ElMessage.warning('请输入问题')
    return
  }
  loading.value = true
  error.value = ''
  answer.value = null

  try {
    // 注意：响应拦截器已经 return res.data，所以 res 就是后端的 Result
    const res = await askAgent(question.value.trim())

    if (res.code === 1) {
      answer.value = res.data        // 这一层的 data 才是 AgentAnswer
    } else {
      error.value = res.msg || '查询失败'
    }
  } catch (e) {
    error.value = e?.message || '网络异常，请稍后重试'
  } finally {
    loading.value = false
  }
}
</script>
