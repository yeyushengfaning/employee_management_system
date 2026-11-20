import api from "./index";

export function askAgent(question){
    return api.post('agent/chat', { question }, { timeout:30000 })
}