import React from 'react'
import { createRoot } from 'react-dom/client'
import { App } from './app.jsx'
import './builtins.js'

createRoot(document.getElementById('root')).render(<App />)
