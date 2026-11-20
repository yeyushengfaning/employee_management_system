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
      <pre style="margin:0;white-space:pre-wrap;word-break:break-all">{{ JSON.stringify(answer, null, 2) }}</pre>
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
